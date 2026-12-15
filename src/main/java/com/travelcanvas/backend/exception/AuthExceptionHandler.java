package com.travelcanvas.backend.exception;

import com.travelcanvas.backend.controller.AuthController;
import com.travelcanvas.backend.controller.MeController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {AuthController.class, MeController.class})
class AuthExceptionHandler {

    @ExceptionHandler(AuthException.class)
    ResponseEntity<ApiError> handleAuthException(AuthException ex) {
        var reason = ex.reason();
        var status = switch (reason) {
            case INVALID_LOGIN_ID, INVALID_PASSWORD, INVALID_NICKNAME, INVALID_CURRENT_PASSWORD ->
                    HttpStatus.BAD_REQUEST;
            case LOGIN_ID_TAKEN -> HttpStatus.CONFLICT;
            case UNAUTHENTICATED -> HttpStatus.UNAUTHORIZED;
            case ONBOARDING_FORBIDDEN -> HttpStatus.FORBIDDEN;
        };
        return ResponseEntity.status(status).body(reason.error());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> handleInvalidRequestBody() {
        var error = ApiError.builder()
                .code("ERR_INVALID_ACCOUNT_INPUT")
                .message("요청 정보를 JSON으로 입력해 주세요.")
                .build();
        return ResponseEntity.badRequest().body(error);
    }
}
