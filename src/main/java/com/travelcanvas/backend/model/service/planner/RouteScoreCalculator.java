package com.travelcanvas.backend.model.service.planner;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import ai.timefold.solver.core.api.score.HardMediumSoftScore;
import ai.timefold.solver.core.api.score.calculator.EasyScoreCalculator;
import com.travelcanvas.backend.model.service.planner.Itinerary.Stop;
import com.travelcanvas.backend.model.service.planner.RoutePlan.Route;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;

public final class RouteScoreCalculator implements EasyScoreCalculator<RoutePlan, HardMediumSoftScore> {

    @Override
    public HardMediumSoftScore calculateScore(RoutePlan plan) {
        long violations = 0;
        long travel = 0;
        int skipped = plan.candidates.size();
        for (var route : plan.routes) {
            var totals = simulate(plan.trip, route, null);
            violations += totals.violations();
            travel += totals.travel();
            skipped -= route.visits.size();
        }
        // A0에는 해석된 필수 조건이 없다. 같은 방문 수에서만 이동시간이 순위를 가른다.
        return HardMediumSoftScore.of(-violations, 0, -travel - skipped * skipPenalty(plan.trip));
    }

    /** 실행 가능한 여행의 총 이동시간 상한보다 1분 큰 미배정 벌점. */
    public static long skipPenalty(Trip trip) {
        return (long) trip.dayCount() * (trip.activity().endMinute() - trip.activity().startMinute()) + 1;
    }

    /** 각 방문이 한 운영 구간 안에 들어갈 때까지 대기한다. 최종 경로에서만 시각을 수집한다. */
    static Totals simulate(Trip trip, Route route, List<Stop> stops) {
        long previous = trip.lodgingId();
        int time = trip.activity().startMinute();
        int travel = 0;
        int violations = 0;
        for (var card : route.visits) {
            int leg = trip.travel(previous, card.placeId());
            travel += leg;
            time += leg;
            int duration = card.duration();
            int earliest = earliestStart(card, route.date, time);
            if (earliest == Integer.MAX_VALUE) {
                violations++;
            } else {
                time = earliest;
            }
            if (stops != null) {
                stops.add(new Stop(card.cardId(), clock(time), clock(time + duration), leg));
            }
            time += duration;
            previous = card.placeId();
        }
        int back = trip.travel(previous, trip.lodgingId());
        if (time + back > trip.activity().endMinute()) {
            violations++;
        }
        return new Totals(violations, travel + back, back);
    }

    static int earliestStart(Candidate card, LocalDate date, int arrival) {
        int earliest = Integer.MAX_VALUE;
        for (var window : card.hours().get(date)) {
            int start = Math.max(arrival, window.startMinute());
            if (start + card.duration() <= window.endMinute()) {
                earliest = Math.min(earliest, start);
            }
        }
        return earliest;
    }

    static LocalTime clock(int minute) {
        return LocalTime.ofSecondOfDay(minute * 60L);
    }

    record Totals(int violations, int travel, int returnTravel) {
    }
}
