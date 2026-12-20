package com.travelcanvas.backend.model.dto.arrange;

import java.util.List;

import lombok.Builder;

@Builder
public record ArrangementApplyResponse(long arrangementId, String status, int movedCount, int skippedCount,
                                       List<Long> skippedCardIds) {
}
