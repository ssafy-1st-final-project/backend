package com.travelcanvas.backend.model.dto.constraint;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import tools.jackson.databind.JsonNode;

@Builder
public record UpdateRequiredVisitRequest(@Schema(implementation = Boolean.class) JsonNode enabled) {
}
