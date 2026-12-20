package com.travelcanvas.backend.model.dto.board;

/** 초대를 수락해 새로 등록된 멤버를 구독자에게 알린다. */
public record BoardMemberEvent(String type, long boardId, BoardDetailResponse.Member member) {

    public BoardMemberEvent(long boardId, BoardDetailResponse.Member member) {
        this("MEMBER_JOINED", boardId, member);
    }
}
