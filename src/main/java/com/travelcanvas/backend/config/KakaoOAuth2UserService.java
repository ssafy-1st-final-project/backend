package com.travelcanvas.backend.config;

import java.util.Map;

import com.travelcanvas.backend.exception.AuthException;
import com.travelcanvas.backend.model.service.AuthService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Component;

@Component
@Profile(KakaoLoginConfig.PROFILE)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class KakaoOAuth2UserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {

    private final AuthService authService;
    private final DefaultOAuth2UserService userInfo = new DefaultOAuth2UserService();

    /** 카카오 사용자 정보를 내부 계정에 연결하고 앱 세션에 사용할 사용자 식별자를 반환한다. */
    @Override
    public OAuth2User loadUser(OAuth2UserRequest request) {
        if (!"kakao".equals(request.getClientRegistration().getRegistrationId())) {
            throw new OAuth2AuthenticationException("unsupported_provider");
        }
        Map<String, Object> attributes;
        long providerUserId;
        try {
            attributes = userInfo.loadUser(request).getAttributes();
            providerUserId = Long.parseLong(String.valueOf(attributes.get("id")));
        } catch (IllegalArgumentException ex) {
            throw new OAuth2AuthenticationException("invalid_user_id");
        }
        if (providerUserId <= 0) {
            throw new OAuth2AuthenticationException("invalid_user_id");
        }

        try {
            long userId = authService.loginWithKakao(Long.toString(providerUserId), suggestedNickname(attributes));
            return new AccountPrincipal(userId, "kakao:" + userId);
        } catch (AuthException ex) {
            throw new OAuth2AuthenticationException(new OAuth2Error("account_unavailable"), ex);
        }
    }

    private String suggestedNickname(Map<String, Object> attributes) {
        if (attributes.get("kakao_account") instanceof Map<?, ?> account
                && account.get("profile") instanceof Map<?, ?> profile
                && profile.get("nickname") instanceof String nickname) {
            return nickname;
        }
        return null;
    }
}
