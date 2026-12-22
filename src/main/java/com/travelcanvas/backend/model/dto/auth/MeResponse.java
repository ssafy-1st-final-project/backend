package com.travelcanvas.backend.model.dto.auth;

import java.time.LocalDateTime;

import lombok.Builder;

@Builder
public record MeResponse(long userId, String provider, String loginId, String nickname,
                         LocalDateTime createdAt, boolean onboarded, boolean developer, int profileColor) {
}
