package com.travelcanvas.backend.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.travelcanvas.backend.exception.ApiError;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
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
    SecurityFilterChain authFilterChain(HttpSecurity http, JsonMapper jsonMapper, Environment environment) {
        return http
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(auth -> {
                    auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/api/v1/auth/csrf").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login").permitAll();
                    if (environment.matchesProfiles(SwaggerConfig.PROFILE)) {
                        auth.requestMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**",
                                "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml").permitAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, ex) -> writeError(response, jsonMapper,
                                HttpStatus.UNAUTHORIZED, "ERR_UNAUTHENTICATED", "로그인이 필요합니다."))
                        .accessDeniedHandler((request, response, ex) -> {
                            if (ex instanceof CsrfException) {
                                writeError(response, jsonMapper, HttpStatus.FORBIDDEN, "ERR_CSRF_INVALID",
                                        "요청 토큰을 다시 발급받아 주세요.");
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
                        .successHandler((request, response, authentication) ->
                                response.setStatus(HttpStatus.NO_CONTENT.value()))
                        .failureHandler((request, response, ex) -> writeError(response, jsonMapper,
                                HttpStatus.UNAUTHORIZED, "ERR_INVALID_CREDENTIALS", "아이디 또는 비밀번호를 확인해 주세요.")))
                .logout(logout -> logout.logoutUrl("/api/v1/logout").deleteCookies("JSESSIONID")
                        .logoutSuccessHandler((request, response, authentication) ->
                                response.setStatus(HttpStatus.NO_CONTENT.value())))
                .build();
    }

    private static WebAuthenticationDetails formLoginDetails(HttpServletRequest request) {
        try {
            String contentType = request.getContentType();
            if (request.getQueryString() == null && contentType != null
                    && MediaType.APPLICATION_FORM_URLENCODED.equalsTypeAndSubtype(MediaType.parseMediaType(contentType))) {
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
        jsonMapper.writeValue(response.getOutputStream(), new ApiError(code, message));
    }
}
