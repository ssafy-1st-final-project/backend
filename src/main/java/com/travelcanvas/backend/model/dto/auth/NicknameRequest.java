package com.travelcanvas.backend.model.dto.auth;

import lombok.Builder;

@Builder
public record NicknameRequest(String nickname) {
}
