package com.travelcanvas.backend.exception;

import lombok.Getter;

@Getter
public final class BoardException extends RuntimeException {
    private final Reason reason;
    private final String field;

    public BoardException(Reason reason, String message) {
        this(reason, message, null);
    }

    public BoardException(Reason reason, String message, String field) {
        super(message);
        this.reason = reason;
        this.field = field;
    }

    public enum Reason {
        INVALID_TRIP, BOARD_FORBIDDEN, NOT_FOUND, INVITE_NOT_FOUND, UNAUTHENTICATED
    }
}
