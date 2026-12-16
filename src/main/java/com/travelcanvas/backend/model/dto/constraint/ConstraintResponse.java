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

    // 응답을 조립하는 중에도 카드 원문이 문자열로 노출되지 않도록 한다.
    public static class ConstraintResponseBuilder {
        @Override
        public String toString() {
            return "ConstraintResponseBuilder";
        }
    }
}
