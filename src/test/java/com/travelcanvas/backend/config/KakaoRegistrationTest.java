package com.travelcanvas.backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"KAKAO_CLIENT_ID=test-client", "KAKAO_CLIENT_SECRET=test-secret"})
@ActiveProfiles({"local", "test-db", "kakao"})
class KakaoRegistrationTest {

    @Autowired
    private ClientRegistrationRepository registrations;

    @Test
    void resolvesKakaoAuthorizationRequestAndCallbackWithoutCallingKakao() {
        var resolver = new DefaultOAuth2AuthorizationRequestResolver(registrations, "/oauth2/authorization");
        var servletRequest = new MockHttpServletRequest("GET", "/oauth2/authorization/kakao");
        servletRequest.setServletPath("/oauth2/authorization/kakao");
        servletRequest.setServerName("127.0.0.1");
        servletRequest.setServerPort(8080);

        var request = resolver.resolve(servletRequest);
        assertThat(request.getAuthorizationUri()).isEqualTo("https://kauth.kakao.com/oauth/authorize");
        assertThat(request.getRedirectUri()).isEqualTo("http://127.0.0.1:8080/login/oauth2/code/kakao");
        assertThat(request.getScopes()).containsExactly("profile_nickname");
        assertThat(request.getState()).isNotBlank();
        var provider = registrations.findByRegistrationId("kakao").getProviderDetails();
        assertThat(provider.getTokenUri()).isEqualTo("https://kauth.kakao.com/oauth/token");
        assertThat(provider.getUserInfoEndpoint().getUserNameAttributeName()).isEqualTo("id");
    }
}
