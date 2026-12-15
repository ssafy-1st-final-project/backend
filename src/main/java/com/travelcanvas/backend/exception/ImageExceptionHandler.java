package com.travelcanvas.backend.exception;

import com.travelcanvas.backend.controller.ImageController;
import com.travelcanvas.backend.exception.ImageException.Reason;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice(assignableTypes = ImageController.class)
class ImageExceptionHandler {

    @ExceptionHandler(MissingServletRequestPartException.class)
    ResponseEntity<ApiError> missingFile() {
        return error(Reason.EMPTY);
    }

    @ExceptionHandler(ImageException.class)
    ResponseEntity<ApiError> handle(ImageException ex) {
        return error(ex.getReason());
    }

    static ResponseEntity<ApiError> error(Reason reason) {
        var status = switch (reason) {
            case EMPTY, INVALID_FILE_COUNT, TOO_LARGE, INVALID_FORMAT, INVALID_DIMENSIONS -> HttpStatus.BAD_REQUEST;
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
