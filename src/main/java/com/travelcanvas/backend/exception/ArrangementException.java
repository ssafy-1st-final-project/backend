package com.travelcanvas.backend.exception;

import lombok.Getter;

@Getter
public final class ArrangementException extends RuntimeException {
    private final Reason reason;

    public ArrangementException(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public enum Reason {
        INVALID_AXIS, NO_CARDS, BOARD_FORBIDDEN, NOT_FOUND, ARRANGEMENT_NOT_FOUND, ARRANGEMENT_STALE
    }
}
