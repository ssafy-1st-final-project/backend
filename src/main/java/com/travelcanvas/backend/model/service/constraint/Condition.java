package com.travelcanvas.backend.model.service.constraint;

import java.util.Map;

public record Condition(String type, long cardId, Map<String, Object> params, String sourceSpan) {
    boolean sameSubject(Condition other) {
        return cardId == other.cardId && type.equals(other.type);
    }

    @Override
    public String toString() {
        return "Condition[type=" + type + ", cardId=" + cardId + "]";
    }
}
