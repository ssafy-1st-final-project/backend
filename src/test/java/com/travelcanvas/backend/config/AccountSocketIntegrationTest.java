package com.travelcanvas.backend.config;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.dto.auth.RegisterRequest;
import com.travelcanvas.backend.model.dto.auth.WithdrawRequest;
import com.travelcanvas.backend.model.service.AuthService;
import lombok.RequiredArgsConstructor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({"local", "test-db"})
class AccountSocketIntegrationTest {
    private static final String PASSWORD = "socket-test-password";

    @Value("${local.server.port}") private int port;
    @Autowired private AuthService auth;
    @Autowired private JsonMapper json;

    @Test
    void logoutClosesOneSessionAndWithdrawalClosesEveryRemainingSession() throws Exception {
        auth.register(RegisterRequest.builder().loginId("socket_user").password(PASSWORD).nickname("바당").build());
        try (var first = browser(); var second = browser()) {
            login(first);
            login(second);
            var firstClosed = connect(first);
            var secondClosed = connect(second);
            change(first, "POST", "/logout", "application/x-www-form-urlencoded", "");
            assertThat(firstClosed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
            assertThat(secondClosed).isNotDone();

            login(first);
            var reopened = connect(first);
            var request = WithdrawRequest.builder().currentPassword(PASSWORD).build();
            change(second, "DELETE", "/me", "application/json", json.writeValueAsString(request));
            assertThat(secondClosed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
            assertThat(reopened.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
            assertThat(get(first, "/me").statusCode()).isEqualTo(401);
            assertThat(get(second, "/me").statusCode()).isEqualTo(401);
        }
    }

    private HttpClient browser() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(5)).build();
    }

    private URI api(String path) {
        return URI.create("http://127.0.0.1:" + port + "/api/v1" + path);
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        var request = HttpRequest.newBuilder(api(path)).timeout(Duration.ofSeconds(5)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void login(HttpClient client) throws Exception {
        change(client, "POST", "/auth/login", "application/x-www-form-urlencoded",
                "loginId=socket_user&password=" + PASSWORD);
    }

    private void change(HttpClient client, String method, String path, String type, String body) throws Exception {
        var token = json.readValue(get(client, "/auth/csrf").body(), CsrfResponse.class);
        var request = HttpRequest.newBuilder(api(path)).timeout(Duration.ofSeconds(5))
                .header(token.headerName(), token.token()).header("Content-Type", type)
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
        assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(204);
    }

    private CompletableFuture<Integer> connect(HttpClient client) throws Exception {
        var closed = new CompletableFuture<Integer>();
        var uri = URI.create("ws://127.0.0.1:" + port + "/test-socket");
        client.newWebSocketBuilder().buildAsync(uri, new WebSocket.Listener() {
            @Override
            public CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
                closed.complete(statusCode);
                return null;
            }
        }).get(5, TimeUnit.SECONDS);
        return closed;
    }

    // 보드 권한과 구독이 연결되기 전까지 테스트 컨텍스트에서만 엔드포인트를 연다.
    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebSocketMessageBroker
    @RequiredArgsConstructor
    static class TestBroker implements WebSocketMessageBrokerConfigurer {
        private final AccountSocketConfig accountSockets;

        @Override
        public void registerStompEndpoints(StompEndpointRegistry registry) {
            registry.addEndpoint("/test-socket").addInterceptors(accountSockets);
        }

        @Override
        public void configureMessageBroker(MessageBrokerRegistry registry) {
            registry.enableSimpleBroker("/test-topic");
        }
    }
}
