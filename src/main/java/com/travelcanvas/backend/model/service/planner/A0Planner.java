package com.travelcanvas.backend.model.service.planner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ai.timefold.solver.core.api.solver.SolverFactory;
import ai.timefold.solver.core.config.constructionheuristic.ConstructionHeuristicPhaseConfig;
import ai.timefold.solver.core.config.localsearch.LocalSearchPhaseConfig;
import ai.timefold.solver.core.config.localsearch.LocalSearchType;
import ai.timefold.solver.core.config.solver.SolverConfig;
import ai.timefold.solver.core.config.solver.termination.TerminationConfig;
import com.travelcanvas.backend.model.service.planner.Itinerary.Day;
import com.travelcanvas.backend.model.service.planner.Itinerary.Exclusion;
import com.travelcanvas.backend.model.service.planner.Itinerary.Reason;
import com.travelcanvas.backend.model.service.planner.Itinerary.Score;
import com.travelcanvas.backend.model.service.planner.Itinerary.Stop;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;

import static com.travelcanvas.backend.model.service.planner.RouteScoreCalculator.clock;
import static com.travelcanvas.backend.model.service.planner.RouteScoreCalculator.earliestStart;

public final class A0Planner {
    private final SolverFactory<RoutePlan> factory = SolverFactory.create(new SolverConfig()
            .withSolutionClass(RoutePlan.class)
            .withEntityClasses(RoutePlan.Route.class)
            .withEasyScoreCalculatorClass(RouteScoreCalculator.class)
            .withRandomSeed(42L)
            .withPhases(new ConstructionHeuristicPhaseConfig(), new LocalSearchPhaseConfig()
                    .withLocalSearchType(LocalSearchType.LATE_ACCEPTANCE)
                    // 더 이상 수락할 수 있는 이동이 없으면 한 단계 안에서도 탐색을 끝내야 한다.
                    .withTerminationConfig(new TerminationConfig().withStepCountLimit(100)
                            .withMoveCountLimit(10_000L))));

    /** 고정 시드와 탐색 단계 수로 외부 호출 없이 A0 일정을 재현한다. */
    public Itinerary plan(Trip trip) {
        var problem = new RoutePlan(trip);
        if (problem.candidates.isEmpty()) {
            problem.score = new RouteScoreCalculator().calculateScore(problem);
            return itinerary(problem);
        }
        return itinerary(factory.buildSolver().solve(problem));
    }

    /** 탐색 종료 후 기존 시각을 유지하면서 추가 방문할 수 있는 후보를 반영한다. */
    Itinerary itinerary(RoutePlan plan) {
        if (plan.score.hardScore() != 0) {
            throw new IllegalStateException("운영시간 또는 하루 활동시간을 위반한 일정입니다.");
        }
        var days = new ArrayList<Day>();
        var cards = new LinkedHashMap<Long, Candidate>();
        plan.candidates.forEach(card -> cards.put(card.cardId(), card));
        var remaining = new LinkedHashMap<>(cards);
        for (var route : plan.routes) {
            var stops = new ArrayList<Stop>();
            var totals = RouteScoreCalculator.simulate(plan.trip, route, stops);
            days.add(new Day(route.date, stops, totals.returnTravel()));
            stops.forEach(stop -> remaining.remove(stop.cardId()));
        }
        long soft = plan.score.softScore();
        while (!remaining.isEmpty()) {
            var insertion = bestInsertion(plan.trip, days, cards, remaining.values());
            if (insertion == null) {
                break;
            }
            insertion.apply(days);
            remaining.remove(insertion.stop().cardId());
            soft += RouteScoreCalculator.skipPenalty(plan.trip) - insertion.extraTravel();
        }
        var exclusions = new ArrayList<Exclusion>();
        for (var card : plan.trip.candidates()) {
            if (card.placeId() == null || remaining.containsKey(card.cardId())) {
                exclusions.add(new Exclusion(card.cardId(), reason(plan.trip, card)));
            }
        }
        var score = new Score(plan.score.hardScore(), plan.score.mediumScore(), soft);
        return new Itinerary(days, exclusions, score);
    }

    /** 숙소 출발과 복귀 구간도 포함한다. 추가 이동이 같으면 날짜·방문 순서·입력 순서대로 선택한다. */
    private Insertion bestInsertion(Trip trip, List<Day> days, Map<Long, Candidate> cards,
                                    Iterable<Candidate> remaining) {
        Insertion best = null;
        for (int d = 0; d < days.size(); d++) {
            var day = days.get(d);
            long from = trip.lodgingId();
            int available = trip.activity().startMinute();
            for (int i = 0; i <= day.stops().size(); i++) {
                var next = i < day.stops().size() ? day.stops().get(i) : null;
                long to = next == null ? trip.lodgingId() : cards.get(next.cardId()).placeId();
                int deadline = next == null ? trip.activity().endMinute() : next.arriveAt().toSecondOfDay() / 60;
                for (var card : remaining) {
                    int inbound = trip.travel(from, card.placeId());
                    int onward = trip.travel(card.placeId(), to);
                    int start = earliestStart(card, day.date(), available + inbound);
                    if (start > deadline - onward - card.duration()) {
                        continue;
                    }
                    int extra = inbound + onward - trip.travel(from, to);
                    if (best == null || extra < best.extraTravel()) {
                        var stop = new Stop(card.cardId(), clock(start), clock(start + card.duration()), inbound);
                        best = new Insertion(d, i, stop, onward, extra);
                    }
                }
                if (next != null) {
                    from = to;
                    available = next.departAt().toSecondOfDay() / 60;
                }
            }
        }
        return best;
    }

    private record Insertion(int dayIndex, int index, Stop stop, int onward, int extraTravel) {
        void apply(List<Day> days) {
            var day = days.get(dayIndex);
            var stops = new ArrayList<>(day.stops());
            int back = day.returnTravelMin();
            if (index == stops.size()) {
                back = onward;
            } else {
                var next = stops.get(index);
                stops.set(index, new Stop(next.cardId(), next.arriveAt(), next.departAt(), onward));
            }
            stops.add(index, stop);
            days.set(dayIndex, new Day(day.date(), stops, back));
        }
    }

    private Reason reason(Trip trip, Candidate card) {
        if (card.placeId() == null) {
            return Reason.NO_LOCATION;
        }
        boolean open = false;
        for (int i = 0; i < trip.dayCount(); i++) {
            for (var hours : card.hours().get(trip.startDate().plusDays(i))) {
                open = true;
                int start = Math.max(trip.activity().startMinute(), hours.startMinute());
                int end = Math.min(trip.activity().endMinute(), hours.endMinute());
                if (start + card.duration() <= end) {
                    return Reason.NO_TIME;
                }
            }
        }
        return open ? Reason.WINDOW_CONFLICT : Reason.CLOSED;
    }
}
