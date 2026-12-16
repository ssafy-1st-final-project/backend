package com.travelcanvas.backend.config;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.travelcanvas.backend.model.dto.auth.NicknameRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"KAKAO_CLIENT_ID=test-client", "KAKAO_CLIENT_SECRET=test-secret",
        "management.endpoints.web.exposure.include=health,info"})
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test-db", "kakao", "swagger"})
class KakaoLoginIntegrationTest {

    private static final HttpServer KAKAO = startMockKakao();
    private static final AtomicInteger UNLINK_CALLS = new AtomicInteger();

    @Autowired private MockMvc mvc;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private OAuth2AuthorizedClientService authorizedClients;

    @DynamicPropertySource
    static void useMockKakao(DynamicPropertyRegistry properties) {
        String base = "http://127.0.0.1:" + KAKAO.getAddress().getPort();
        properties.add("spring.security.oauth2.client.provider.kakao.token-uri", () -> base + "/token");
        properties.add("spring.security.oauth2.client.provider.kakao.user-info-uri", () -> base + "/user");
        properties.add("kakao.unlink-url", () -> base + "/unlink");
        properties.add("KAKAO_ADMIN_KEY", () -> "mock-admin");
    }

    @AfterAll
    static void stopMockKakao() {
        KAKAO.stop(0);
    }

    @Test
    void describesKakaoRedirectsInOpenApi() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/oauth2/authorization/kakao'].get.responses['302'].headers.Location")
                        .exists())
                .andExpect(jsonPath("$.paths['/login/oauth2/code/kakao'].get.responses['302']").exists())
                .andExpect(jsonPath("$.paths['/login/oauth2/code/kakao'].get.parameters[?(@.name == 'state')].required")
                        .value(contains(true)))
                .andExpect(jsonPath("$.paths['/ws'].get.responses['101']").exists());
    }

    @Test
    void firstLoginCopiesSuggestedNicknameAndRequiresOnboardingBeforeProtectedAccess() throws Exception {
        var session = new MockHttpSession();
        var beforeLoginCsrf = csrf(session);
        var state = beginLogin(session);
        String anonymousSessionId = session.getId();

        callback(session, state, "with-profile").andExpect(redirectedUrl("/login"));
        assertThat(session.getId()).isNotEqualTo(anonymousSessionId);

        var me = mvc.perform(get("/api/v1/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("KAKAO"))
                .andExpect(jsonPath("$.loginId").isEmpty())
                .andExpect(jsonPath("$.nickname").value("제주친구"))
                .andExpect(jsonPath("$.onboarded").value(false))
                .andReturn().getResponse();
        long userId = jsonMapper.readTree(me.getContentAsByteArray()).get("userId").asLong();
        OAuth2AuthorizedClient storedClient = authorizedClients.loadAuthorizedClient("kakao", "kakao:" + userId);
        assertThat(storedClient).isNull();

        mvc.perform(get("/actuator/info").session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_ONBOARDING_REQUIRED"));
        mvc.perform(get("/ws").session(session).header("Connection", "Upgrade").header("Upgrade", "websocket"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_ONBOARDING_REQUIRED"));
        onboard(session, beforeLoginCsrf, "탐라")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_CSRF_INVALID"));

        var token = csrf(session);
        mvc.perform(get("/api/v1/images/invalid.png").session(session))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_ONBOARDING_REQUIRED"));
        mvc.perform(multipart("/api/v1/boards/201/images").file("file", new byte[1])
                        .session(session).header(token.headerName(), token.token()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_ONBOARDING_REQUIRED"));
        onboard(session, token, "   ").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_INVALID_NICKNAME"));
        onboard(session, token, "  탐라  ").andExpect(status().isOk())
                .andExpect(jsonPath("$.nickname").value("탐라"))
                .andExpect(jsonPath("$.onboarded").value(true));
        mvc.perform(get("/actuator/info").session(session)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/logout").session(session).header(token.headerName(), token.token()))
                .andExpect(status().isNoContent());
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void noNicknameCanBeEnteredAndTheConfirmedAccountIsReusedInOtherSessions() throws Exception {
        var firstSession = new MockHttpSession();
        callback(firstSession, beginLogin(firstSession), "without-profile").andExpect(redirectedUrl("/login"));
        mvc.perform(get("/api/v1/me").session(firstSession))
                .andExpect(jsonPath("$.nickname").value(""));

        var secondSession = new MockHttpSession();
        callback(secondSession, beginLogin(secondSession), "without-profile").andExpect(redirectedUrl("/login"));
        var token = csrf(firstSession);
        onboard(firstSession, token, "바당").andExpect(jsonPath("$.onboarded").value(true));
        onboard(firstSession, token, "덮어쓰기").andExpect(jsonPath("$.nickname").value("바당"));
        mvc.perform(get("/actuator/info").session(secondSession)).andExpect(status().isOk());

        var newSession = new MockHttpSession();
        callback(newSession, beginLogin(newSession), "without-profile").andExpect(redirectedUrl("/login"));
        mvc.perform(get("/api/v1/me").session(newSession))
                .andExpect(jsonPath("$.nickname").value("바당"))
                .andExpect(jsonPath("$.onboarded").value(true));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_account WHERE provider_user_id = '9002'", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void rejectsCancelledCallbacksInvalidStateAndDeletedAccounts() throws Exception {
        var cancelled = new MockHttpSession();
        mvc.perform(get("/login/oauth2/code/kakao").session(cancelled)
                        .queryParam("state", beginLogin(cancelled)).queryParam("error", "access_denied"))
                .andExpect(redirectedUrl("/login?error=oauth"));

        var wrongState = new MockHttpSession();
        beginLogin(wrongState);
        callback(wrongState, "wrong-state", "with-profile").andExpect(redirectedUrl("/login?error=oauth"));

        jdbc.update("""
                INSERT INTO user_account (provider, provider_user_id, nickname, onboarded, deleted_at)
                VALUES ('KAKAO', '9003', '탈퇴 회원', TRUE, CURRENT_TIMESTAMP)
                """);
        var deleted = new MockHttpSession();
        callback(deleted, beginLogin(deleted), "deleted-account").andExpect(redirectedUrl("/login?error=oauth"));
        mvc.perform(get("/api/v1/me").session(deleted)).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_account WHERE provider_user_id = '9003'", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void withdrawsAfterOnboardingEvenWhenKakaoUnlinkFails() throws Exception {
        var first = new MockHttpSession();
        var second = new MockHttpSession();
        callback(first, beginLogin(first), "withdraw").andExpect(redirectedUrl("/login"));
        callback(second, beginLogin(second), "withdraw").andExpect(redirectedUrl("/login"));
        var token = csrf(first);
        mvc.perform(delete("/api/v1/me").session(first).header(token.headerName(), token.token()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_ONBOARDING_REQUIRED"));
        var nickname = NicknameRequest.builder().nickname("탐라").build();
        mvc.perform(patch("/api/v1/me").session(first).header(token.headerName(), token.token())
                        .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsBytes(nickname)))
                .andExpect(status().isForbidden());
        onboard(first, token, "바다").andExpect(status().isOk());
        mvc.perform(patch("/api/v1/me").session(first).header(token.headerName(), token.token())
                        .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsBytes(nickname)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nickname").value("탐라"));
        mvc.perform(delete("/api/v1/me").session(first).header(token.headerName(), token.token()))
                .andExpect(status().isNoContent());
        assertThat(first.isInvalid()).isTrue();
        assertThat(second.isInvalid()).isTrue();
        assertThat(UNLINK_CALLS.get()).isEqualTo(1);
        var retry = new MockHttpSession();
        callback(retry, beginLogin(retry), "withdraw").andExpect(redirectedUrl("/login?error=oauth"));
    }

    private String beginLogin(MockHttpSession session) throws Exception {
        String location = mvc.perform(get("/oauth2/authorization/kakao").session(session))
                .andExpect(status().isFound()).andReturn().getResponse().getRedirectedUrl();
        var redirect = UriComponentsBuilder.fromUriString(location).build();
        assertThat(redirect.getHost()).isEqualTo("kauth.kakao.com");
        return UriUtils.decode(redirect.getQueryParams().getFirst("state"), StandardCharsets.UTF_8);
    }

    private ResultActions callback(MockHttpSession session, String state, String code) throws Exception {
        return mvc.perform(get("/login/oauth2/code/kakao").session(session)
                .queryParam("code", code).queryParam("state", state).with(request -> {
                    request.setRequestedSessionId(session.getId());
                    request.setRequestedSessionIdValid(true);
                    return request;
                }));
    }

    private ResultActions onboard(MockHttpSession session, CsrfHeader csrf, String nickname) throws Exception {
        var request = NicknameRequest.builder()
                .nickname(nickname)
                .build();
        return mvc.perform(post("/api/v1/me/onboarding").session(session)
                .header(csrf.headerName(), csrf.token()).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsBytes(request)));
    }

    private CsrfHeader csrf(MockHttpSession session) throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf").session(session))
                .andExpect(status().isOk()).andReturn().getResponse();
        return jsonMapper.readValue(response.getContentAsByteArray(), CsrfHeader.class);
    }

    private record CsrfHeader(String headerName, String token) {
    }

    private static HttpServer startMockKakao() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/token", exchange -> {
                String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String code = switch (form) {
                    case String value when value.contains("code=with-profile") -> "with-profile";
                    case String value when value.contains("code=without-profile") -> "without-profile";
                    case String value when value.contains("code=deleted-account") -> "deleted-account";
                    case String value when value.contains("code=withdraw") -> "withdraw";
                    default -> throw new IllegalArgumentException("Unexpected mock authorization code");
                };
                respond(exchange, """
                        {"access_token":"%s","token_type":"Bearer","expires_in":3600,"refresh_token":"mock-refresh"}
                        """.formatted(code));
            });
            server.createContext("/user", exchange -> {
                String body = switch (exchange.getRequestHeaders().getFirst("Authorization")) {
                    case "Bearer with-profile" -> """
                            {"id":9001,"kakao_account":{"profile":{"nickname":"제주친구"}}}
                            """;
                    case "Bearer without-profile" -> "{\"id\":9002}";
                    case "Bearer deleted-account" -> "{\"id\":9003}";
                    case "Bearer withdraw" -> "{\"id\":9004}";
                    default -> throw new IllegalArgumentException("Unexpected mock access token");
                };
                respond(exchange, body);
            });
            server.createContext("/unlink", exchange -> {
                try (exchange) {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    if ("POST".equals(exchange.getRequestMethod())
                            && "KakaoAK mock-admin".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                            && body.contains("target_id_type=user_id") && body.contains("target_id=9004")) {
                        UNLINK_CALLS.incrementAndGet();
                    }
                    exchange.sendResponseHeaders(503, -1);
                }
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot start mock Kakao server", ex);
        }
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        try (exchange) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
