package com.travelcanvas.backend.exception;

import com.travelcanvas.backend.controller.ArrangementController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = ArrangementController.class)
class ArrangementExceptionHandler {

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> invalidBody() {
        return invalidAxis();
    }

    @ExceptionHandler(ArrangementException.class)
    ResponseEntity<ApiError> handle(ArrangementException ex) {
        var error = ApiError.builder().code("ERR_" + ex.getReason().name());
        return switch (ex.getReason()) {
            case INVALID_AXIS -> invalidAxis();
            case NO_CARDS -> ResponseEntity.badRequest().body(error.message("정리할 카드가 없습니다.").build());
            case BOARD_FORBIDDEN -> ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(error.message("보드 참여자만 정리할 수 있습니다.").build());
            case NOT_FOUND -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(error.message("보드를 찾을 수 없습니다.").build());
            case ARRANGEMENT_NOT_FOUND -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(error.code("ERR_NOT_FOUND").message("정리 미리보기를 찾을 수 없습니다.").build());
            case ARRANGEMENT_STALE -> ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(error.message("이미 처리한 정리입니다. 새 미리보기를 열어 주세요.").build());
        };
    }

    private ResponseEntity<ApiError> invalidAxis() {
        return ResponseEntity.badRequest().body(ApiError.builder()
                .code("ERR_INVALID_AXIS").message("정리 기준을 REGION 또는 THEME으로 선택해 주세요.").field("axis").build());
    }
}
