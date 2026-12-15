package com.travelcanvas.backend.model.dto.card;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

@Builder
public record CreateCardRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"관광지", "음식·카페", "체험", "쇼핑", "숙소", "기타"})
        String category,
        @Schema(maxLength = 500) String nameDesc,
        @Schema(description = "같은 보드에 업로드한 이미지 ID") String imageId,
        @Schema(description = "장소 검색 결과의 ID") Long placeId,
        @Schema(defaultValue = "0") Integer posX,
        @Schema(defaultValue = "0") Integer posY) {
}
