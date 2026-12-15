package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.auth.MeResponse;
import com.travelcanvas.backend.model.dto.auth.NicknameRequest;
import com.travelcanvas.backend.model.dto.auth.WithdrawRequest;
import com.travelcanvas.backend.model.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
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
                                  @RequestBody NicknameRequest request) {
        return authService.completeKakaoOnboarding(account.userId(), request.nickname());
    }

    @PatchMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "내 닉네임 수정")
    MeResponse updateNickname(@AuthenticationPrincipal AccountPrincipal account,
                              @RequestBody NicknameRequest request) {
        return authService.updateNickname(account.userId(), request.nickname());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "회원 탈퇴", description = "일반 계정은 현재 비밀번호를 JSON으로 보내고, 카카오 계정은 본문 없이 요청합니다.")
    void withdraw(@AuthenticationPrincipal AccountPrincipal account,
                  @RequestBody(required = false) WithdrawRequest request) {
        authService.withdraw(account.userId(), request == null ? null : request.currentPassword());
    }
}
