package com.travelcanvas.backend.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.travelcanvas.backend.exception.ApiError;
import com.travelcanvas.backend.exception.OnboardingRequiredException;
import com.travelcanvas.backend.model.service.AuthService;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.oauth2.client.OAuth2LoginConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.security.web.csrf.CsrfException;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    @Bean
    BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    SecurityFilterChain authFilterChain(HttpSecurity http, JsonMapper jsonMapper, Environment environment,
                                       AuthService authService, AccountSessions sessions,
                                       ObjectProvider<Customizer<OAuth2LoginConfigurer<HttpSecurity>>> kakaoLogin) {
        kakaoLogin.ifAvailable(http::oauth2Login);
        return http
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(auth -> {
                    auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/api/v1/auth/csrf",
                                    "/api/v1/invites/{inviteToken}").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login")
                            .permitAll();
                    if (environment.matchesProfiles(SwaggerConfig.PROFILE)) {
                        auth.requestMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**",
                                "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml").permitAll();
                    }
                    // 첫 닉네임 확인 전에도 본인 상태를 조회하고 온보딩을 완료할 수 있어야 한다.
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/me").authenticated()
                            .requestMatchers(HttpMethod.POST, "/api/v1/me/onboarding").authenticated()
                            .requestMatchers("/api/v1/benchmarks/**").access((authentication, context) -> {
                                var authn = authentication.get();
                                var access = requireOnboarded(authn, authService);
                                // 세션 생성 뒤 부여하거나 회수한 권한도 바로 반영한다.
                                return new AuthorizationDecision(access.isGranted()
                                        && authn.getPrincipal() instanceof AccountPrincipal account
                                        && authService.getProfile(account.userId()).developer());
                            })
                            .anyRequest().access((authentication, context) ->
                                    requireOnboarded(authentication.get(), authService));
                })
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, ex) -> writeError(response, jsonMapper,
                                HttpStatus.UNAUTHORIZED, "ERR_UNAUTHENTICATED", "로그인이 필요합니다."))
                        .accessDeniedHandler((request, response, ex) -> {
                            if (ex instanceof CsrfException) {
                                writeError(response, jsonMapper, HttpStatus.FORBIDDEN, "ERR_CSRF_INVALID",
                                        "요청 토큰을 다시 발급받아 주세요.");
                            } else if (ex instanceof OnboardingRequiredException) {
                                writeError(response, jsonMapper, HttpStatus.FORBIDDEN, "ERR_ONBOARDING_REQUIRED",
                                        "카카오 가입을 완료하려면 닉네임을 확인해 주세요.");
                            } else {
                                writeError(response, jsonMapper, HttpStatus.FORBIDDEN, "ERR_FORBIDDEN",
                                        "접근할 수 없습니다.");
                            }
                        }))
                .formLogin(login -> login
                        .loginPage("/api/v1/auth/login")
                        .loginProcessingUrl("/api/v1/auth/login")
                        .usernameParameter("loginId")
                        .authenticationDetailsSource(SecurityConfig::formLoginDetails)
                        .successHandler((request, response, authentication) -> {
                            if (sessions.register(request, authentication)) {
                                response.setStatus(HttpStatus.NO_CONTENT.value());
                            } else {
                                writeError(response, jsonMapper, HttpStatus.UNAUTHORIZED,
                                        "ERR_INVALID_CREDENTIALS", "아이디 또는 비밀번호를 확인해 주세요.");
                            }
                        })
                        .failureHandler((request, response, ex) -> writeError(response, jsonMapper,
                                HttpStatus.UNAUTHORIZED, "ERR_INVALID_CREDENTIALS", "아이디 또는 비밀번호를 확인해 주세요.")))
                .logout(logout -> logout.logoutUrl("/api/v1/logout").deleteCookies("JSESSIONID")
                        .logoutSuccessHandler((request, response, authentication) ->
                                response.setStatus(HttpStatus.NO_CONTENT.value())))
                .build();
    }

    /** 서비스에서 판단한 계정 접근 상태를 Spring Security의 인가 결과로 변환한다. */
    private static AuthorizationDecision requireOnboarded(Authentication authentication, AuthService authService) {
        if (!(authentication.getPrincipal() instanceof AccountPrincipal account)) {
            return new AuthorizationDecision(false);
        }
        return switch (authService.checkAccountAccess(account.userId())) {
            case ALLOWED -> new AuthorizationDecision(true);
            case ACCOUNT_UNAVAILABLE -> throw new InsufficientAuthenticationException("Account unavailable");
            case ONBOARDING_REQUIRED -> throw new OnboardingRequiredException();
        };
    }

    private static WebAuthenticationDetails formLoginDetails(HttpServletRequest request) {
        try {
            String contentType = request.getContentType();
            // 자격증명이 URL 기록에 남는 사용을 피하도록 로그인 입력은 폼 본문으로 받는다.
            if (request.getQueryString() == null && contentType != null
                    && MediaType.APPLICATION_FORM_URLENCODED
                            .equalsTypeAndSubtype(MediaType.parseMediaType(contentType))) {
                return new WebAuthenticationDetails(request);
            }
        } catch (InvalidMediaTypeException ex) {
            throw new BadCredentialsException("Expected a form-encoded login", ex);
        }
        throw new BadCredentialsException("Expected a form-encoded login");
    }

    private static void writeError(HttpServletResponse response, JsonMapper jsonMapper,
                                   HttpStatus status, String code, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        var error = ApiError.builder()
                .code(code)
                .message(message)
                .build();
        jsonMapper.writeValue(response.getOutputStream(), error);
    }
}
