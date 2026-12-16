package com.travelcanvas.backend.model.dto.constraint;

import java.util.Map;

import lombok.Builder;

@Builder
public record ConstraintResponse(long constraintId, long cardId, String type, Map<String, Object> params,
                                 String sourceSpan, String origin, boolean enabled) {
    @Override
    public String toString() {
        return "ConstraintResponse[constraintId=" + constraintId + ", type=" + type + "]";
    }
}
