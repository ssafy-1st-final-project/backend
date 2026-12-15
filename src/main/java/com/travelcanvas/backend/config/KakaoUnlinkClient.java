package com.travelcanvas.backend.config;

import java.time.Duration;

import com.travelcanvas.backend.model.service.AuthService.AccountWithdrawn;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Slf4j
@Component
@Profile(KakaoLoginConfig.PROFILE)
class KakaoUnlinkClient {

    private final String adminKey;
    private final RestClient client;

    KakaoUnlinkClient(@Value("${KAKAO_ADMIN_KEY:}") String adminKey,
                      @Value("${kakao.unlink-url:https://kapi.kakao.com/v1/user/unlink}") String url) {
        this.adminKey = adminKey;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder().requestFactory(factory).baseUrl(url).build();
    }

    /** 앱 접근을 먼저 차단한다. 외부 실패 시 응답 본문이나 인증 정보는 남기지 않는다. */
    @Order(1)
    @TransactionalEventListener
    void unlink(AccountWithdrawn event) {
        if (event.kakaoUserId() == null) {
            return;
        }
        if (adminKey.isBlank()) {
            log.warn("어드민 키가 없어 탈퇴 계정의 카카오 연결을 해제하지 못했습니다.");
            return;
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("target_id_type", "user_id");
        form.add("target_id", event.kakaoUserId());
        try {
            client.post().header(HttpHeaders.AUTHORIZATION, "KakaoAK " + adminKey)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().toBodilessEntity();
        } catch (RestClientException ex) {
            log.warn("탈퇴 계정의 카카오 연결 해제 요청에 실패했습니다.");
        }
    }
}
