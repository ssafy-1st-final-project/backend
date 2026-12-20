package com.travelcanvas.backend.config;

import com.travelcanvas.backend.model.dto.board.BoardCardDeletedEvent;
import com.travelcanvas.backend.model.dto.board.BoardCardEvent;
import com.travelcanvas.backend.model.dto.board.BoardCardsMovedEvent;
import com.travelcanvas.backend.model.dto.board.BoardDeletedEvent;
import com.travelcanvas.backend.model.dto.board.BoardMemberEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequiredArgsConstructor
class BoardSocketEventListener {
    private final SimpMessagingTemplate messages;

    /** 카드 저장이 커밋된 뒤 해당 보드의 구독자에게만 이벤트를 전송한다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void sendCardEvent(BoardCardEvent event) {
        messages.convertAndSend(BoardSocketConfig.BOARD_TOPIC_PREFIX + "/" + event.boardId(), event);
    }

    /** 정리가 커밋된 뒤 변경된 좌표 전체를 해당 보드에 한 이벤트로 전송한다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void sendCardsMovedEvent(BoardCardsMovedEvent event) {
        messages.convertAndSend(BoardSocketConfig.BOARD_TOPIC_PREFIX + "/" + event.boardId(), event);
    }

    /** 삭제가 커밋된 뒤 해당 보드의 캔버스에서 카드를 제거할 이벤트를 전송한다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void sendCardDeletedEvent(BoardCardDeletedEvent event) {
        messages.convertAndSend(BoardSocketConfig.BOARD_TOPIC_PREFIX + "/" + event.boardId(), event);
    }

    /** 커밋 후 보드 구독자와 각 멤버의 내 보드 목록에 삭제를 알린다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void sendBoardDeletedEvent(BoardDeletedEvent event) {
        var message = new BoardDeletedEvent.Message("BOARD_DELETED", event.boardId());
        messages.convertAndSend(BoardSocketConfig.BOARD_TOPIC_PREFIX + "/" + event.boardId(), message);
        for (long userId : event.recipientIds()) {
            var destination = BoardSocketConfig.BOARD_LIST_TOPIC_PREFIX + "/" + userId
                    + BoardSocketConfig.BOARD_LIST_TOPIC_SUFFIX;
            messages.convertAndSend(destination, message);
        }
    }

    /** 입장이 커밋된 뒤 해당 보드의 멤버 목록을 갱신할 이벤트를 전송한다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void sendMemberEvent(BoardMemberEvent event) {
        messages.convertAndSend(BoardSocketConfig.BOARD_TOPIC_PREFIX + "/" + event.boardId(), event);
    }
}
