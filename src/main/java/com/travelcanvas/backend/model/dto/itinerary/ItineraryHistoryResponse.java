package com.travelcanvas.backend.model.dto.itinerary;

import java.time.LocalDateTime;
import java.util.List;

import lombok.Builder;

@Builder
public record ItineraryHistoryResponse(List<Item> items) {
    @Builder
    public record Item(long itineraryId, LocalDateTime confirmedAt, LocalDateTime createdAt,
                       long visitCount, long excludedCount) {
    }
}
