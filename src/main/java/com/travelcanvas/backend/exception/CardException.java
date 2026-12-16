package com.travelcanvas.backend.exception;

import lombok.Getter;

@Getter
public final class CardException extends RuntimeException {
    private final Reason reason;
    private final String field;

    public CardException(Reason reason, String message) {
        this(reason, message, null);
    }

    public CardException(Reason reason, String message, String field) {
        super(message);
        this.reason = reason;
        this.field = field;
    }

    public enum Reason {
        CATEGORY_REQUIRED, INVALID_CARD, BOARD_FORBIDDEN, NOT_FOUND, CARD_VERSION
    }
}
