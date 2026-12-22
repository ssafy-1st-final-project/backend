package com.travelcanvas.backend.model.service.planner;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
import org.springframework.stereotype.Component;

import static com.travelcanvas.backend.model.service.planner.RouteScoreCalculator.clock;

@Component
public final class ItineraryPlanner {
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

    /** 고정된 시드와 탐색 한도로 매번 새 솔버를 실행한다. */
    public Itinerary plan(PlanningInput input) {
        var problem = new RoutePlan(input.trip(), VisitRules.compile(input));
        if (problem.candidates.isEmpty()) {
            problem.score = new RouteScoreCalculator().calculateScore(problem);
            return itinerary(problem);
        }
        return itinerary(factory.buildSolver().solve(problem));
    }

    /** 탐색 종료 후 기존 시각과 방문 순서를 유지하면서 추가 방문할 수 있는 후보를 반영한다. */
    Itinerary itinerary(RoutePlan plan) {
        if (plan.score.hardScore() != 0) {
            throw new IllegalStateException("강한 제약을 위반한 일정입니다.");
        }
        var days = new ArrayList<Day>();
        var cards = new LinkedHashMap<Long, Candidate>();
        plan.candidates.forEach(card -> cards.put(card.cardId(), card));
        var remaining = new LinkedHashMap<>(cards);
        for (var route : plan.routes) {
            var stops = new ArrayList<Stop>();
            var totals = RouteScoreCalculator.simulate(plan, route, stops);
            days.add(new Day(route.date, stops, totals.returnTravel()));
            stops.forEach(stop -> remaining.remove(stop.cardId()));
        }
        long medium = plan.score.mediumScore();
        long soft = plan.score.softScore();
        var orderBlocked = new HashSet<Long>();
        while (!remaining.isEmpty()) {
            orderBlocked.clear();
            var insertion = bestInsertion(plan, days, cards, remaining.values(), orderBlocked);
            if (insertion == null) {
                break;
            }
            insertion.apply(days);
            remaining.remove(insertion.stop().cardId());
            medium += insertion.required() ? 1 : 0;
            soft += insertion.gain();
        }
        var exclusions = new ArrayList<Exclusion>();
        for (var card : plan.trip.candidates()) {
            if (card.placeId() == null) {
                exclusions.add(new Exclusion(card.cardId(), Reason.NO_LOCATION));
            } else if (remaining.containsKey(card.cardId()) && orderBlocked.contains(card.cardId())) {
                exclusions.add(new Exclusion(card.cardId(), Reason.WINDOW_CONFLICT));
            } else if (remaining.containsKey(card.cardId())) {
                var reason = plan.rules.get(card).excluded();
                exclusions.add(new Exclusion(card.cardId(), reason == null ? Reason.NO_TIME : reason));
            }
        }
        return new Itinerary(days, exclusions, new Score(plan.score.hardScore(), medium, soft));
    }

    /** 숙소 출발과 복귀도 포함하고, 추가 점수가 같으면 날짜·방문 순서·입력 순서대로 선택한다. */
    private Insertion bestInsertion(RoutePlan plan, List<Day> days, Map<Long, Candidate> cards,
                                    Iterable<Candidate> remaining, Set<Long> orderBlocked) {
        var trip = plan.trip;
        Insertion best = null;
        var positions = new LinkedHashMap<Long, Integer>();
        int usedDays = 0;
        for (var day : days) {
            if (!day.stops().isEmpty()) {
                usedDays++;
            }
            day.stops().forEach(stop -> positions.put(stop.cardId(), positions.size()));
        }
        long emptyPenalty = DayBalance.emptyPenalty(trip, positions.size(), usedDays);
        long skipPenalty = DayBalance.skipPenalty(trip);
        int position = 0;
        for (int d = 0; d < days.size(); d++) {
            var day = days.get(d);
            // 원래 방문 시각은 고정되므로 삽입한 날의 체류·이동 증분만 비교한다.
            long active = day.returnTravelMin();
            for (var stop : day.stops()) {
                active += stop.travelMin() + ChronoUnit.MINUTES.between(stop.arriveAt(), stop.departAt());
            }
            long loadPenalty = DayBalance.loadPenalty(trip, active);
            int nextUsedDays = day.stops().isEmpty() ? usedDays + 1 : usedDays;
            long emptyGain = emptyPenalty - DayBalance.emptyPenalty(trip, positions.size() + 1, nextUsedDays);
            long from = trip.lodgingId();
            int available = trip.activity().startMinute();
            for (int i = 0; i <= day.stops().size(); i++) {
                var next = i < day.stops().size() ? day.stops().get(i) : null;
                long to = next == null ? trip.lodgingId() : cards.get(next.cardId()).placeId();
                int deadline = next == null ? trip.activity().endMinute() : next.arriveAt().toSecondOfDay() / 60;
                for (var card : remaining) {
                    var visit = plan.rules.get(card);
                    if (visit.excluded() != null) {
                        continue;
                    }
                    int inbound = trip.travel(from, card.placeId());
                    int onward = trip.travel(card.placeId(), to);
                    int start = visit.earliestStart(day.date(), available + inbound);
                    if (start > deadline - onward - visit.duration()) {
                        continue;
                    }
                    if (!plan.rules.canInsert(card.cardId(), position, positions)) {
                        orderBlocked.add(card.cardId());
                        continue;
                    }
                    int extra = inbound + onward - trip.travel(from, to);
                    long newLoad = DayBalance.loadPenalty(trip, active + extra + visit.duration());
                    long gain = visit.weight() * skipPenalty - extra + emptyGain + loadPenalty - newLoad;
                    if (best == null || (visit.required() && !best.required())
                            || (visit.required() == best.required() && gain > best.gain())) {
                        var stop = new Stop(card.cardId(), clock(start), clock(start + visit.duration()), inbound);
                        best = new Insertion(d, i, stop, onward, visit.required(), gain);
                    }
                }
                if (next != null) {
                    position++;
                    from = to;
                    available = next.departAt().toSecondOfDay() / 60;
                }
            }
        }
        return best;
    }

    private record Insertion(int dayIndex, int index, Stop stop, int onward, boolean required, long gain) {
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
}
