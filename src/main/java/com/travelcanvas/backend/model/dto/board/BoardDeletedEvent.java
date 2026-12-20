package com.travelcanvas.backend.model.dto.board;

import java.util.List;

/** 비활성화가 완료된 보드를 해당 구독자에게 알린다. */
public record BoardDeletedEvent(long boardId, List<Long> recipientIds) {

    public record Message(String type, long boardId) {
    }
}
