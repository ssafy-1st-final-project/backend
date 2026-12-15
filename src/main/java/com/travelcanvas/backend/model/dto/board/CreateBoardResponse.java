package com.travelcanvas.backend.model.dto.board;

import lombok.Builder;

@Builder
public record CreateBoardResponse(long boardId, String inviteToken) {

    @Override
    public String toString() {
        return "CreateBoardResponse[boardId=" + boardId + "]";
    }

    public static class CreateBoardResponseBuilder {
        @Override
        public String toString() {
            return "CreateBoardResponseBuilder";
        }
    }
}
