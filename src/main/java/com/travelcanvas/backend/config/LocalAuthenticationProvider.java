package com.travelcanvas.backend.config;

import java.util.List;

import com.travelcanvas.backend.model.service.AuthService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class LocalAuthenticationProvider implements AuthenticationProvider {

    private final AuthService authService;

    /** 일반 로그인 요청을 서비스에 전달하고 결과를 Spring Security 인증 객체로 변환한다. */
    @Override
    public Authentication authenticate(Authentication authentication) {
        var login = authService.loginWithPassword(authentication.getName(), (String) authentication.getCredentials())
                .orElseThrow(() -> new BadCredentialsException("Invalid credentials"));
        return UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(login.userId(), login.loginId()), null, List.of());
    }

    @Override
    public boolean supports(Class<?> authenticationType) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authenticationType);
    }
}
