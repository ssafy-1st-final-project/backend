package com.travelcanvas.backend.model.dto.place;

import java.time.LocalTime;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

@Builder
@Schema(description = "장소의 운영시간 원문과 미확인 시 일정 계산에 사용할 기본 시간")
public record PlaceOpeningHours(String raw, boolean unverified, LocalTime defaultStart, LocalTime defaultEnd) {
}
