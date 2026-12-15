package com.travelcanvas.backend.model.dto.arrange;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

@Builder
public record ArrangementRequest(@Schema(allowableValues = {"REGION", "THEME"}) String axis) {
}
