package com.travelcanvas.backend.model.dto.constraint;

import java.util.List;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import tools.jackson.databind.JsonNode;

@Builder
public record CreateCandidateSetRequest(
        @ArraySchema(minItems = 1, uniqueItems = true, schema = @Schema(implementation = Long.class))
        List<JsonNode> cardIds) {
}
