package com.travelcanvas.backend.model.dto.constraint;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import tools.jackson.databind.JsonNode;

@Builder
public record UpdateConstraintRequest(
        @Schema(implementation = Boolean.class) JsonNode enabled,
        @Schema(type = "object", description = "시간대(start, end), 여행 일차(day) 또는 체류시간(minutes)",
                example = "{\"start\":\"18:00\",\"end\":\"21:00\"}") JsonNode params) {
}
