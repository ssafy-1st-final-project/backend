package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.service.board.BoardService;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.SendTo;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
class BoardCursorController {
    private final BoardService boards;

    /** 좌표만 받아 현재 세션의 보드 멤버 ID로 전달한다. 두 좌표가 모두 null이면 커서를 숨긴다. */
    @MessageMapping("/boards/{boardId}/cursor")
    @SendTo("/topic/boards/{boardId}")
    CursorEvent cursor(@DestinationVariable long boardId, Position position, Authentication authentication) {
        if ((position.x() == null) != (position.y() == null)) return null;
        var account = (AccountPrincipal) authentication.getPrincipal();
        Long memberId = boards.activeCursorMember(boardId, account.userId());
        if (memberId == null) return null;
        return new CursorEvent("CURSOR_MOVED", boardId, memberId, position.x(), position.y());
    }

    record Position(Integer x, Integer y) {}
    record CursorEvent(String type, long boardId, long memberId, Integer x, Integer y) {}
}
