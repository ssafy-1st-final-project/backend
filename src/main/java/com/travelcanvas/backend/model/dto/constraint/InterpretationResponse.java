package com.travelcanvas.backend.model.dto.constraint;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record InterpretationResponse(
        long candidateSetId, @Schema(allowableValues = {"AI", "RULE_ONLY"}) String mode,
        @Schema(allowableValues = {"NO_TEXT", "AI_DISABLED", "BUDGET_BLOCKED", "MODEL_FAILED", "INVALID_OUTPUT"})
        String reason,
        List<ConstraintResponse> constraints, List<Long> missingLocationCardIds) {
}
