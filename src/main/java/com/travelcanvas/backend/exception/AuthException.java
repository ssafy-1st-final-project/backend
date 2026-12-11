package com.travelcanvas.backend.exception;

public final class AuthException extends RuntimeException {

    private final Reason reason;

    public AuthException(Reason reason) {
        super(reason.error().code());
        this.reason = reason;
    }

    Reason reason() {
        return reason;
    }

    public enum Reason {
        INVALID_LOGIN_ID(new ApiError("ERR_INVALID_ACCOUNT_INPUT", "아이디는 영문·숫자·밑줄 4~20자여야 합니다.", "loginId")),
        INVALID_PASSWORD(new ApiError("ERR_INVALID_ACCOUNT_INPUT",
                "비밀번호는 12자 이상, UTF-8로 72바이트 이하여야 합니다.", "password")),
        INVALID_NICKNAME(new ApiError("ERR_INVALID_NICKNAME", "닉네임은 1~20자여야 합니다.", "nickname")),
        LOGIN_ID_TAKEN(new ApiError("ERR_LOGIN_ID_TAKEN", "이미 사용 중인 아이디입니다.", "loginId"));

        private final ApiError error;

        Reason(ApiError error) {
            this.error = error;
        }

        ApiError error() {
            return error;
        }
    }
}
