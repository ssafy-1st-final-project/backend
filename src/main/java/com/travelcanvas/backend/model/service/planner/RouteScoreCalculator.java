package com.travelcanvas.backend.model.service.planner;

import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;

import ai.timefold.solver.core.api.score.HardMediumSoftScore;
import ai.timefold.solver.core.api.score.calculator.EasyScoreCalculator;
import com.travelcanvas.backend.model.service.planner.Itinerary.Stop;
import com.travelcanvas.backend.model.service.planner.RoutePlan.Route;

public final class RouteScoreCalculator implements EasyScoreCalculator<RoutePlan, HardMediumSoftScore> {

    /** 양쪽 모두 배정된 방문의 순서와 시간 위반, 필수 방문 누락, 이동·선호 벌점 순으로 최소화한다. */
    @Override
    public HardMediumSoftScore calculateScore(RoutePlan plan) {
        long violations = 0;
        long travel = 0;
        var positions = new HashMap<Long, Integer>();
        for (var route : plan.routes) {
            var totals = simulate(plan, route, null);
            violations += totals.violations();
            travel += totals.travel();
            for (var card : route.visits) {
                positions.put(card.cardId(), positions.size());
            }
        }
        for (var order : plan.rules.orders()) {
            var before = positions.get(order.cardId());
            var after = positions.get(order.afterCardId());
            if (before != null && after != null && before >= after) {
                violations++;
            }
        }
        long missingRequired = 0;
        long penalty = 0;
        for (var card : plan.candidates) {
            var visit = plan.rules.get(card);
            if (positions.containsKey(card.cardId())) {
                penalty += Math.max(0, -visit.weight());
            } else {
                missingRequired += visit.required() ? 1 : 0;
                penalty += Math.max(0, visit.weight());
            }
        }
        return HardMediumSoftScore.of(-violations, -missingRequired, -travel - penalty * skipPenalty(plan.trip));
    }

    /** 실행 가능한 여행의 총 이동시간 상한보다 1분 큰 미배정 벌점. */
    public static long skipPenalty(Trip trip) {
        return (long) trip.dayCount() * (trip.activity().endMinute() - trip.activity().startMinute()) + 1;
    }

    /** 각 방문이 한 운영 구간 안에 들어갈 때까지 대기한다. 최종 경로에서만 시각을 수집한다. */
    static Totals simulate(RoutePlan plan, Route route, List<Stop> stops) {
        var trip = plan.trip;
        long previous = trip.lodgingId();
        int time = trip.activity().startMinute();
        int travel = 0;
        int violations = 0;
        for (var card : route.visits) {
            int leg = trip.travel(previous, card.placeId());
            travel += leg;
            time += leg;
            var visit = plan.rules.get(card);
            int duration = visit.duration();
            int earliest = visit.earliestStart(route.date, time);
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

    static LocalTime clock(int minute) {
        return LocalTime.ofSecondOfDay(minute * 60L);
    }

    record Totals(int violations, int travel, int returnTravel) {
    }
}
