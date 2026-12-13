package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.auth.MeResponse;
import com.travelcanvas.backend.model.dto.auth.OnboardingRequest;
import com.travelcanvas.backend.model.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me")
@Tag(name = "인증")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class MeController {

    private final AuthService authService;

    @GetMapping
    @Operation(summary = "내 정보 및 온보딩 상태 조회")
    MeResponse profile(@AuthenticationPrincipal AccountPrincipal account) {
        return authService.getProfile(account.userId());
    }

    @PostMapping(path = "/onboarding", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "카카오 첫 닉네임 확인")
    MeResponse completeOnboarding(@AuthenticationPrincipal AccountPrincipal account,
                                  @RequestBody OnboardingRequest request) {
        return authService.completeKakaoOnboarding(account.userId(), request.nickname());
    }
}
