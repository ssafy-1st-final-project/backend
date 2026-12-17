package com.travelcanvas.backend.exception;

import com.travelcanvas.backend.controller.BoardController;
import com.travelcanvas.backend.exception.BoardException.Reason;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = BoardController.class)
class BoardExceptionHandler {

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> invalidBody() {
        return handle(new BoardException(Reason.INVALID_TRIP, "보드 입력과 날짜·시간 형식을 확인해 주세요."));
    }

    @ExceptionHandler(BoardException.class)
    ResponseEntity<ApiError> handle(BoardException ex) {
        var status = switch (ex.getReason()) {
            case INVALID_TRIP -> HttpStatus.BAD_REQUEST;
            case BOARD_FORBIDDEN -> HttpStatus.FORBIDDEN;
            case NOT_FOUND, INVITE_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case UNAUTHENTICATED -> HttpStatus.UNAUTHORIZED;
        };
        var error = ApiError.builder()
                .code("ERR_" + ex.getReason().name())
                .message(ex.getMessage())
                .field(ex.getField())
                .build();
        return ResponseEntity.status(status).body(error);
    }
}
