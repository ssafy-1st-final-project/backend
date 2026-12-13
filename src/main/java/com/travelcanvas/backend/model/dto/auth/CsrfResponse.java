package com.travelcanvas.backend.model.dto.auth;

import lombok.Builder;

@Builder
public record CsrfResponse(String headerName, String token) {

    // 응답과 빌더를 문자열로 출력할 때 CSRF 토큰을 숨긴다.
    @Override
    public String toString() {
        return "CsrfResponse";
    }

    public static class CsrfResponseBuilder {
        @Override
        public String toString() {
            return "CsrfResponseBuilder";
        }
    }
}
