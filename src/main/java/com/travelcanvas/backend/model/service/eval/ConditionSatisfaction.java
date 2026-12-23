package com.travelcanvas.backend.model.service.eval;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.VisitRule;
import com.travelcanvas.backend.model.service.planner.VisitRule.Preference;

public final class ConditionSatisfaction {
    private ConditionSatisfaction() {
    }

    /** 명시 조건마다 한 번씩 센다. 방문하지 않은 카드에서는 명시적으로 제외된 AVOID만 충족한다. */
    public static int count(PlanningInput input, Itinerary plan) {
        return (int) matches(input, plan).stream().filter(Boolean::booleanValue).count();
    }

    /** 합계와 각 조건의 상세 반영 여부가 같은 판정 결과를 쓰도록 원래 규칙 순서대로 반환한다. */
    public static List<Boolean> matches(PlanningInput input, Itinerary plan) {
        var visits = new HashMap<Long, Visit>();
        for (var day : plan.days()) {
            for (var stop : day.stops()) {
                visits.putIfAbsent(stop.cardId(), new Visit(day.date(), stop, visits.size()));
            }
        }
        var excluded = plan.exclusions().stream().map(Itinerary.Exclusion::cardId).collect(Collectors.toSet());
        var results = new ArrayList<Boolean>();
        for (var rule : input.rules()) {
            var visit = visits.get(rule.cardId());
            boolean satisfied = visit != null ? visit.matches(rule, input, visits)
                    : excluded.contains(rule.cardId()) && rule instanceof VisitRule.Priority priority
                            && priority.preference() == Preference.AVOID;
            results.add(satisfied);
        }
        return List.copyOf(results);
    }

    private record Visit(LocalDate date, Itinerary.Stop stop, int index) {
        boolean matches(VisitRule rule, PlanningInput input, Map<Long, Visit> visits) {
            return switch (rule) {
                case VisitRule.Priority priority -> priority.preference() != Preference.AVOID;
                case VisitRule.DayPin pin -> input.trip().startDate().plusDays(pin.day() - 1L).equals(date);
                case VisitRule.WeatherRequirement weather -> input.weather().get(date) == weather.weather();
                case VisitRule.Stay stay -> Duration.between(stop.arriveAt(), stop.departAt())
                        .equals(Duration.ofMinutes(stay.minutes()));
                case VisitRule.TimeWindow timed -> !stop.arriveAt().isBefore(timed.window().start())
                        && !stop.departAt().isAfter(timed.window().end());
                case VisitRule.Order order -> {
                    var after = visits.get(order.afterCardId());
                    yield after != null && index < after.index();
                }
            };
        }
    }
}
