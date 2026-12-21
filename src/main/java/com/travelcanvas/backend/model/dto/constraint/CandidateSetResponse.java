package com.travelcanvas.backend.model.dto.constraint;

import java.util.List;

import lombok.Builder;

@Builder
public record CandidateSetResponse(long candidateSetId, List<Long> cardIds, List<Long> missingLocationCardIds,
                                   List<CardSnapshot> candidates) {
    @Builder
    public record CardSnapshot(long cardId, String category, String nameDesc, Long placeId, String placeName) {
        @Override
        public String toString() {
            return "CardSnapshot[cardId=" + cardId + "]";
        }
    }
}
