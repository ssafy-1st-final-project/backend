package com.travelcanvas.backend.model.dto.board;

import lombok.Builder;

@Builder
public record JoinBoardResponse(long boardId, long memberId, String role) {
}
