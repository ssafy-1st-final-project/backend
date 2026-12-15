package com.travelcanvas.backend.exception;

import com.travelcanvas.backend.exception.ImageException.Reason;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@RestControllerAdvice
class ImageExceptionHandler {

    // 서블릿의 파일 크기 검사는 컨트롤러가 선택되기 전에 실패할 수 있다.
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ApiError> tooLarge() {
        return error(Reason.TOO_LARGE);
    }

    @ExceptionHandler(ImageException.class)
    ResponseEntity<ApiError> handle(ImageException ex) {
        return error(ex.getReason());
    }

    private ResponseEntity<ApiError> error(Reason reason) {
        var status = switch (reason) {
            case EMPTY, TOO_LARGE, INVALID_FORMAT, INVALID_DIMENSIONS -> HttpStatus.BAD_REQUEST;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case BOARD_NOT_FOUND, NOT_FOUND -> HttpStatus.NOT_FOUND;
            case STORAGE -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
        var error = ApiError.builder()
                .code(reason.code)
                .message(reason.message)
                .field(status == HttpStatus.BAD_REQUEST ? "file" : null)
                .build();
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(error);
    }
}
