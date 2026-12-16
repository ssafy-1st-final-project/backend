package com.travelcanvas.backend.exception;

import com.travelcanvas.backend.controller.CardController;
import com.travelcanvas.backend.exception.CardException.Reason;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = CardController.class)
class CardExceptionHandler {

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> invalidBody() {
        return handle(new CardException(Reason.INVALID_CARD, "카드 입력 형식을 확인해 주세요."));
    }

    @ExceptionHandler(CardException.class)
    ResponseEntity<ApiError> handle(CardException ex) {
        var status = switch (ex.getReason()) {
            case CATEGORY_REQUIRED, INVALID_CARD -> HttpStatus.BAD_REQUEST;
            case BOARD_FORBIDDEN -> HttpStatus.FORBIDDEN;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CARD_VERSION -> HttpStatus.CONFLICT;
        };
        var error = ApiError.builder()
                .code("ERR_" + ex.getReason().name())
                .message(ex.getMessage())
                .field(ex.getField())
                .build();
        return ResponseEntity.status(status).body(error);
    }
}
