package com.travelcanvas.backend.model.dto.board;

import java.time.LocalDate;

import lombok.Builder;

@Builder
public record BoardInviteResponse(long boardId, String title, LocalDate startDate, LocalDate endDate,
                                  String creatorNickname, boolean alreadyMember) {
}
