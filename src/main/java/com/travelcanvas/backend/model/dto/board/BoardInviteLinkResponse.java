package com.travelcanvas.backend.model.dto.board;

import lombok.Builder;

/** 보드 멤버가 공유할 수 있는 초대 토큰이다. */
@Builder
public record BoardInviteLinkResponse(String inviteToken) {
}
