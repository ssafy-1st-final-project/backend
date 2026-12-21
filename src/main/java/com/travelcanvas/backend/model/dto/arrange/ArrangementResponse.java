package com.travelcanvas.backend.model.dto.arrange;

import java.util.List;

import lombok.Builder;

@Builder
public record ArrangementResponse(long arrangementId, String axis, String mode, String reason, String status,
                                  List<Group> groups, List<Item> items) {
    @Builder
    public record Group(String key, int cardCount) {
    }

    @Builder
    public record Item(long cardId, Assignment region, Assignment theme, Point from, Point to) {
    }

    @Builder
    public record Assignment(String key, String origin, String sourceSpan) {
    }

    @Builder
    public record Point(int x, int y) {
    }
}
