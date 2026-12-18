package com.travelcanvas.backend.model.dto.board;

/** 삭제가 완료된 카드의 ID를 해당 보드 구독자에게 알린다. */
public record BoardCardDeletedEvent(String type, long boardId, long cardId) {

    public BoardCardDeletedEvent(long boardId, long cardId) {
        this("CARD_DELETED", boardId, cardId);
    }
}
