package com.travelcanvas.backend.exception;

import com.travelcanvas.backend.exception.ImageException.Reason;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

// 서블릿의 파일 크기 검사는 컨트롤러가 선택되기 전에 실패할 수 있다.
@RestControllerAdvice
class MultipartExceptionHandler {

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ApiError> tooLarge() {
        return ImageExceptionHandler.error(Reason.TOO_LARGE);
    }
}
