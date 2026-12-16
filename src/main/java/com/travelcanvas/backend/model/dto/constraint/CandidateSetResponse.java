package com.travelcanvas.backend.model.dto.constraint;

import java.util.List;

import lombok.Builder;

@Builder
public record CandidateSetResponse(long candidateSetId, List<Long> cardIds, List<Long> missingLocationCardIds) {
}
