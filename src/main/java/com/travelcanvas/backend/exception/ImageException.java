package com.travelcanvas.backend.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
public final class ImageException extends RuntimeException {
    private final Reason reason;

    public ImageException(Reason reason) {
        this(reason, null);
    }

    public ImageException(Reason reason, Throwable cause) {
        super(reason.message, cause);
        this.reason = reason;
    }

    @RequiredArgsConstructor
    public enum Reason {
        EMPTY("ERR_IMAGE_INVALID", "이미지 파일을 선택해 주세요."),
        INVALID_FILE_COUNT("ERR_IMAGE_INVALID", "이미지는 한 번에 한 장만 올릴 수 있습니다."),
        TOO_LARGE("ERR_IMAGE_INVALID", "이미지는 5MB까지 올릴 수 있습니다."),
        INVALID_FORMAT("ERR_IMAGE_INVALID", "열 수 있는 PNG, JPEG, WebP 이미지를 선택해 주세요."),
        INVALID_DIMENSIONS("ERR_IMAGE_INVALID", "이미지 해상도가 너무 큽니다. 크기를 줄여 주세요."),
        FORBIDDEN("ERR_BOARD_FORBIDDEN", "보드 참여자만 이미지를 이용할 수 있습니다."),
        BOARD_NOT_FOUND("ERR_NOT_FOUND", "보드를 찾을 수 없습니다."),
        NOT_FOUND("ERR_NOT_FOUND", "이미지를 찾을 수 없습니다."),
        STORAGE("ERR_IMAGE_STORAGE", "이미지를 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.");

        final String code;
        final String message;
    }
}
