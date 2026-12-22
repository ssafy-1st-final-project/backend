package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.dto.auth.RegisterRequest;
import com.travelcanvas.backend.model.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "인증")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AuthController {

    private final AuthService authService;

    @GetMapping("/csrf")
    @Operation(summary = "CSRF 토큰 발급")
    CsrfResponse csrf(@Parameter(hidden = true) CsrfToken csrfToken) {
        return CsrfResponse.builder()
                .headerName(csrfToken.getHeaderName())
                .token(csrfToken.getToken())
                .build();
    }

    @PostMapping(path = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "일반 회원가입", description = """
            아이디는 영문·숫자·밑줄 4~20자, 비밀번호는 12자 이상 UTF-8로 72바이트 이하입니다.
            닉네임은 첫 로그인 후 온보딩 화면에서 확인합니다. 기존 클라이언트가 함께 보내면 가입 시 확정합니다.
            """)
    void register(@RequestBody RegisterRequest request) {
        authService.register(request);
    }
}
