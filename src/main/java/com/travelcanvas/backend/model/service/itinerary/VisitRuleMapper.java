package com.travelcanvas.backend.model.service.itinerary;

import java.time.LocalTime;

import com.travelcanvas.backend.exception.ConstraintException;
import com.travelcanvas.backend.exception.ConstraintException.Reason;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.VisitRule;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import tools.jackson.databind.JsonNode;

public final class VisitRuleMapper {
    private VisitRuleMapper() {
    }

    /** 일정 생성과 평가에서 검증된 조건을 같은 솔버 입력으로 변환한다. */
    public static VisitRule from(long id, long card, String type, JsonNode params) {
        return switch (type) {
            case "MUST_VISIT", "NICE_TO_HAVE", "AVOID" ->
                    new VisitRule.Priority(id, card, VisitRule.Preference.valueOf(type));
            case "DAY_PIN" -> new VisitRule.DayPin(id, card, params.required("day").asInt());
            case "DURATION" -> new VisitRule.Stay(id, card, params.required("minutes").asInt());
            case "ORDER" -> new VisitRule.Order(id, card, params.required("afterCardId").asLong());
            case "WEATHER" ->
                    new VisitRule.WeatherRequirement(id, card, Weather.valueOf(params.required("weather").asString()));
            case "TIME_WINDOW" -> new VisitRule.TimeWindow(id, card, new Trip.Window(
                    LocalTime.parse(params.required("start").asString()),
                    LocalTime.parse(params.required("end").asString())));
            // 아직 수정하지 않은 기존 묶음도 동일한 방문 시간대로 계산한다.
            case "MEAL_SLOT" -> new VisitRule.TimeWindow(id, card,
                    VisitRule.Meal.valueOf(params.required("slot").asString()).window());
            default -> throw new ConstraintException(Reason.VALIDATION);
        };
    }
}
