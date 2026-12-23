package com.travelcanvas.backend.model.dto.board;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import lombok.Builder;

@Builder
public record BoardListResponse(List<Item> items) {

    public record CardPreview(long cardId, String category, String imageUrl) {}

    public record MemberPreview(long memberId, String nickname, int profileColor) {}

    @Builder
    public record Item(long boardId, String title, LocalDate startDate, LocalDate endDate, String role,
                       long memberCount, boolean confirmed, LocalDateTime updatedAt,
                       List<CardPreview> previewCards, List<MemberPreview> previewMembers) {
    }
}
