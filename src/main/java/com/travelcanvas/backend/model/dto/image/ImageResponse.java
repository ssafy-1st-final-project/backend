package com.travelcanvas.backend.model.dto.image;

import lombok.Builder;

@Builder
public record ImageResponse(String imageId, String imageUrl) {
}
