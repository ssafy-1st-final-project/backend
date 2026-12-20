package com.travelcanvas.backend.model.dto.place;

import java.util.List;

import lombok.Builder;

@Builder
public record PlaceSearchResponse(List<Item> items) {

    @Builder
    public record Item(long placeId, String name, String address, PlaceOpeningHours openingHours) {
    }
}
