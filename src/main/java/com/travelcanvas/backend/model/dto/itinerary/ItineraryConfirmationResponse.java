package com.travelcanvas.backend.model.dto.itinerary;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

@Builder
public record ItineraryConfirmationResponse(long itineraryId, @Schema(allowableValues = "CONFIRMED") String status) {
}
