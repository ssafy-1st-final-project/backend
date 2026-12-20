package com.travelcanvas.backend.model.dto.board;

import java.util.List;

/** 한 번의 정리 적용으로 커밋된 카드 좌표와 버전이다. */
public record BoardCardsMovedEvent(String type, long boardId, long arrangementId, long byMemberId, List<Move> cards) {
    public BoardCardsMovedEvent(long boardId, long arrangementId, long byMemberId, List<Move> cards) {
        this("CARDS_MOVED", boardId, arrangementId, byMemberId, List.copyOf(cards));
    }

    public record Move(long cardId, int x, int y, int version) {
    }
}
