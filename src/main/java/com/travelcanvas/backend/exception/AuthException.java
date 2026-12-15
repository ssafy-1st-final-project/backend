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
        INVALID_LOGIN_ID("ERR_INVALID_ACCOUNT_INPUT", "아이디는 영문·숫자·밑줄 4~20자여야 합니다.", "loginId"),
        INVALID_PASSWORD("ERR_INVALID_ACCOUNT_INPUT", "비밀번호는 12자 이상, UTF-8로 72바이트 이하여야 합니다.", "password"),
        INVALID_NICKNAME("ERR_INVALID_NICKNAME", "닉네임은 1~20자여야 합니다.", "nickname"),
        INVALID_CURRENT_PASSWORD("ERR_INVALID_CURRENT_PASSWORD", "현재 비밀번호를 확인해 주세요.", "currentPassword"),
        LOGIN_ID_TAKEN("ERR_LOGIN_ID_TAKEN", "이미 사용 중인 아이디입니다.", "loginId"),
        UNAUTHENTICATED("ERR_UNAUTHENTICATED", "로그인이 필요합니다.", null),
        ONBOARDING_FORBIDDEN("ERR_FORBIDDEN", "카카오 계정만 닉네임을 확인할 수 있습니다.", null);

        private final ApiError error;

        Reason(String code, String message, String field) {
            this.error = ApiError.builder()
                    .code(code)
                    .message(message)
                    .field(field)
                    .build();
        }

        ApiError error() {
            return error;
        }
    }
}
