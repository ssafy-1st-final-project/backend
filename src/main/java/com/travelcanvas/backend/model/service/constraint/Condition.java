package com.travelcanvas.backend.model.service.constraint;

import java.util.Map;

public record Condition(String type, long cardId, Map<String, Object> params, String sourceSpan) {
    @Override
    public String toString() {
        return "Condition[type=" + type + ", cardId=" + cardId + "]";
    }
}
