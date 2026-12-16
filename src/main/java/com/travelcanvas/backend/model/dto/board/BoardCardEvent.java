package com.travelcanvas.backend.model.dto.board;

/** 보드 구독자에게 전달할 카드 변경 유형과 저장된 카드 상태다. */
public record BoardCardEvent(Type type, long boardId, BoardDetailResponse.Card card) {

    public enum Type {
        CARD_CREATED, CARD_UPDATED, CARD_MOVED
    }
}
