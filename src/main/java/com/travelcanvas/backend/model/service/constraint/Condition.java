package com.travelcanvas.backend.model.service.constraint;

import java.util.Map;

public record Condition(String type, long cardId, Map<String, Object> params, String sourceSpan) {
    /** 사용자 수정과 같은 제안만 덮어쓴다. 별도 근거의 시간대나 다른 목적지의 순서는 남긴다. */
    boolean overrides(Condition proposal) {
        if (cardId != proposal.cardId || !type.equals(proposal.type)) {
            return false;
        }
        return switch (type) {
            case "DURATION" -> true;
            case "ORDER" -> ((Number) params.get("afterCardId")).longValue()
                    == ((Number) proposal.params.get("afterCardId")).longValue();
            default -> sourceSpan.contains(proposal.sourceSpan) || proposal.sourceSpan.contains(sourceSpan);
        };
    }

    @Override
    public String toString() {
        return "Condition[type=" + type + ", cardId=" + cardId + "]";
    }
}
