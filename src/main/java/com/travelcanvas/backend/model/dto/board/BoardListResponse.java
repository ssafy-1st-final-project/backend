package com.travelcanvas.backend.model.dto.board;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import lombok.Builder;

@Builder
public record BoardListResponse(List<Item> items) {

    @Builder
    public record Item(long boardId, String title, LocalDate startDate, LocalDate endDate, String role,
                       long memberCount, boolean confirmed, LocalDateTime updatedAt) {
    }
}
