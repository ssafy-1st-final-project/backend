package com.travelcanvas.backend.model.service.planner;

import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;

import ai.timefold.solver.core.api.score.HardMediumSoftScore;
import ai.timefold.solver.core.api.score.calculator.EasyScoreCalculator;
import com.travelcanvas.backend.model.service.planner.Itinerary.Stop;
import com.travelcanvas.backend.model.service.planner.RoutePlan.Route;

public final class RouteScoreCalculator implements EasyScoreCalculator<RoutePlan, HardMediumSoftScore> {

    /** 시간·순서 위반, 필수 방문 누락, 방문 선호와 이동·활동량 벌점 순으로 최소화한다. */
    @Override
    public HardMediumSoftScore calculateScore(RoutePlan plan) {
        long violations = 0;
        long cost = 0;
        int usedDays = 0;
        var positions = new HashMap<Long, Integer>();
        for (var route : plan.routes) {
            var totals = simulate(plan, route, null);
            violations += totals.violations();
            cost += totals.travel() + DayBalance.loadPenalty(plan.trip, totals.activeMinutes());
            if (!route.visits.isEmpty()) {
                usedDays++;
            }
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
        cost += DayBalance.emptyPenalty(plan.trip, positions.size(), usedDays);
        cost += penalty * DayBalance.skipPenalty(plan.trip);
        return HardMediumSoftScore.of(-violations, -missingRequired, -cost);
    }

    /** 각 방문이 한 운영 구간 안에 들어갈 때까지 대기한다. 최종 경로에서만 시각을 수집한다. */
    static Totals simulate(RoutePlan plan, Route route, List<Stop> stops) {
        var trip = plan.trip;
        long previous = trip.lodgingId();
        int time = trip.activity().startMinute();
        int travel = 0;
        int stay = 0;
        int violations = 0;
        for (var card : route.visits) {
            int leg = trip.travel(previous, card.placeId());
            travel += leg;
            time += leg;
            var visit = plan.rules.get(card);
            int duration = visit.duration();
            stay += duration;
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
        return new Totals(violations, travel + back, back, travel + back + stay);
    }

    static LocalTime clock(int minute) {
        return LocalTime.ofSecondOfDay(minute * 60L);
    }

    record Totals(int violations, int travel, int returnTravel, int activeMinutes) {
    }
}
