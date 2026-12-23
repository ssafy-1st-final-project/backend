package com.travelcanvas.backend.model.service.constraint;

import java.util.Map;

import com.travelcanvas.backend.model.service.planner.VisitRule.Meal;

public record Condition(String type, long cardId, Map<String, Object> params, String sourceSpan) {
    /** 모델 응답과 과거 저장본의 식사 구간을 같은 방문 시간대로 바꾼다. */
    public Condition normalized() {
        if (!"MEAL_SLOT".equals(type)) {
            return this;
        }
        if (params == null || params.size() != 1 || !(params.get("slot") instanceof String slot)) {
            throw new IllegalArgumentException("INVALID_PARAMS");
        }
        Meal meal;
        try {
            meal = Meal.valueOf(slot);
        } catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException("INVALID_PARAMS");
        }
        var window = meal.window();
        return new Condition("TIME_WINDOW", cardId,
                Map.of("start", window.start().toString(), "end", window.end().toString()), sourceSpan);
    }

    boolean sameSubject(Condition other) {
        return cardId == other.cardId && type.equals(other.type);
    }

    @Override
    public String toString() {
        return "Condition[type=" + type + ", cardId=" + cardId + "]";
    }
}
