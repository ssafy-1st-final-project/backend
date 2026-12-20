package com.travelcanvas.backend.model.service.planner;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** A0은 해석 결과 없이 카테고리 기본 체류시간만 사용한다. */
@Component
@RequiredArgsConstructor
public final class A0Planner {
    private final ItineraryPlanner planner;

    public Itinerary plan(Trip trip) {
        return planner.plan(PlanningInput.baseline(trip));
    }
}
