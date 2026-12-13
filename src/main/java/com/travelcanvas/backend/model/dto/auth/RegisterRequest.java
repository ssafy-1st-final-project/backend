package com.travelcanvas.backend.model.dto.auth;

import lombok.Builder;

@Builder
public record RegisterRequest(String loginId, String password, String nickname) {

    // 요청 객체를 문자열로 출력할 때 비밀번호가 노출되지 않도록 한다.
    @Override
    public String toString() {
        return "RegisterRequest";
    }

    // Lombok 빌더의 문자열 표현에도 비밀번호를 넣지 않는다.
    public static class RegisterRequestBuilder {
        @Override
        public String toString() {
            return "RegisterRequestBuilder";
        }
    }
}
