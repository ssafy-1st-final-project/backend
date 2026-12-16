package com.travelcanvas.backend.model.dto.card;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import tools.jackson.databind.JsonNode;

/** 수정하지 않는 필드와 명시적으로 null을 보낸 필드를 구분한다. */
@Builder
@Schema(description = "version과 수정할 필드를 하나 이상 보냅니다. 생략한 필드는 유지됩니다.")
public record UpdateCardRequest(
        @Schema(implementation = Integer.class, minimum = "0", requiredMode = Schema.RequiredMode.REQUIRED)
        JsonNode version,
        @Schema(implementation = String.class,
                allowableValues = {"관광지", "음식·카페", "체험", "쇼핑", "숙소", "기타"})
        JsonNode category,
        @Schema(implementation = String.class, maxLength = 500, nullable = true) JsonNode nameDesc,
        @Schema(implementation = String.class, description = "같은 보드에 업로드한 이미지 ID", nullable = true)
        JsonNode imageId,
        @Schema(implementation = Long.class, description = "활성 장소 ID", nullable = true) JsonNode placeId,
        @Schema(implementation = Integer.class) JsonNode posX,
        @Schema(implementation = Integer.class) JsonNode posY) {

    public boolean hasChanges() {
        return hasContentChanges() || posX != null || posY != null;
    }

    public boolean hasContentChanges() {
        return category != null || nameDesc != null || imageId != null || placeId != null;
    }
}
