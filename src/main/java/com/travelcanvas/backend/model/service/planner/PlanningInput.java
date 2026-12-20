package com.travelcanvas.backend.model.service.planner;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;

/** 솔버와 독립 채점기에 같은 여행·활성 조건·예보를 전달한다. */
public record PlanningInput(Trip trip, List<VisitRule> rules, Map<LocalDate, Weather> weather) {
    public PlanningInput {
        rules = List.copyOf(rules);
        weather = Map.copyOf(weather);
    }

    public static PlanningInput baseline(Trip trip) {
        return new PlanningInput(trip, List.of(), Map.of());
    }
}
