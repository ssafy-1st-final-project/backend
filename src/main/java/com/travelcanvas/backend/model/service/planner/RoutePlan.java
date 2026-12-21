package com.travelcanvas.backend.model.service.planner;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import ai.timefold.solver.core.api.domain.common.PlanningId;
import ai.timefold.solver.core.api.domain.entity.PlanningEntity;
import ai.timefold.solver.core.api.domain.solution.PlanningEntityCollectionProperty;
import ai.timefold.solver.core.api.domain.solution.PlanningScore;
import ai.timefold.solver.core.api.domain.solution.PlanningSolution;
import ai.timefold.solver.core.api.domain.solution.ProblemFactCollectionProperty;
import ai.timefold.solver.core.api.domain.solution.ProblemFactProperty;
import ai.timefold.solver.core.api.domain.valuerange.ValueRangeProvider;
import ai.timefold.solver.core.api.domain.variable.PlanningListVariable;
import ai.timefold.solver.core.api.score.HardMediumSoftScore;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@PlanningSolution
public class RoutePlan {
    @ProblemFactProperty
    Trip trip;

    @ProblemFactProperty
    VisitRules rules;

    @ValueRangeProvider(id = "candidates")
    @ProblemFactCollectionProperty
    List<Candidate> candidates;

    @PlanningEntityCollectionProperty
    List<Route> routes;

    @PlanningScore
    HardMediumSoftScore score;

    public RoutePlan() {
    }

    RoutePlan(Trip trip, VisitRules rules) {
        this.trip = trip;
        this.rules = rules;
        // 초기 배치에서 선택 방문이 시간을 모두 차지하지 않도록 필수 후보부터 검토한다.
        candidates = trip.candidates().stream()
                .filter(card -> card.placeId() != null)
                .sorted(Comparator.comparingInt(card -> rules.get(card).required() ? 0 : 1))
                .toList();
        routes = new ArrayList<>();
        for (int i = 0; i < trip.dayCount(); i++) {
            var route = new Route();
            route.date = trip.startDate().plusDays(i);
            routes.add(route);
        }
    }

    @Getter
    @Setter
    @PlanningEntity
    public static class Route {
        @PlanningId
        LocalDate date;

        @PlanningListVariable(valueRangeProviderRefs = "candidates", allowsUnassignedValues = true)
        List<Candidate> visits = new ArrayList<>();
    }
}
