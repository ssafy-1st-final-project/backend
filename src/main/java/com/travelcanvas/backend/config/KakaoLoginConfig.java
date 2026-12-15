package com.travelcanvas.backend.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.oauth2.client.OAuth2LoginConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.web.DefaultRedirectStrategy;

@Configuration(proxyBeanMethods = false)
@Profile(KakaoLoginConfig.PROFILE)
class KakaoLoginConfig {

    static final String PROFILE = "kakao";

    /** 카카오 콜백의 사용자 조회와 성공·실패 뒤 화면 이동을 설정한다. */
    @Bean
    Customizer<OAuth2LoginConfigurer<HttpSecurity>> kakaoLogin(KakaoOAuth2UserService kakaoUsers,
                                                               AccountSessions sessions) {
        var redirects = new DefaultRedirectStrategy();
        return oauth -> oauth.loginPage("/login")
                .userInfoEndpoint(userInfo -> userInfo.userService(kakaoUsers))
                .authorizedClientRepository(new LoginOnlyAuthorizedClientRepository())
                .successHandler((request, response, authentication) -> {
                    boolean active = sessions.register(request, authentication);
                    redirects.sendRedirect(request, response, active ? "/login" : "/login?error=oauth");
                })
                .failureHandler((request, response, exception) ->
                        redirects.sendRedirect(request, response, "/login?error=oauth"));
    }

    // 카카오 토큰은 콜백 중 사용자 정보 조회에만 쓰므로 이후 앱 세션에 저장하지 않는다.
    private static final class LoginOnlyAuthorizedClientRepository implements OAuth2AuthorizedClientRepository {

        @Override
        public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String registrationId,
                Authentication principal, HttpServletRequest request) {
            return null;
        }

        @Override
        public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication principal,
                HttpServletRequest request, HttpServletResponse response) {
        }

        @Override
        public void removeAuthorizedClient(String registrationId, Authentication principal,
                HttpServletRequest request, HttpServletResponse response) {
        }
    }
}
