package com.travelcanvas.backend.model.dto.arrange;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

@Builder
public record ArrangementRequest(@Schema(allowableValues = {"REGION", "THEME"}) String axis,
                                 @Schema(description = "정리 기준을 바꿀 때 직전 미리보기 ID") Long sourceArrangementId) {
}
