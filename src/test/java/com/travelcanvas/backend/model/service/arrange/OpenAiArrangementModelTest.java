package com.travelcanvas.backend.model.service.arrange;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiArrangementModelTest {

    @Test
    void usesOnlyTheLocalMockAndRequestsStructuredOutputWithoutStorage() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var received = new AtomicReference<String>();
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                var body = """
                        {"id":"mock","created":1,"model":"mock","object":"chat.completion",
                         "choices":[{"index":0,"finish_reason":"stop",
                         "message":{"role":"assistant","content":"{\\"assignments\\":[]}"}}],
                         "usage":{"prompt_tokens":17,"completion_tokens":8,"total_tokens":25}}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var prompt = new ArrangementPrompt();
            var model = new OpenAiArrangementModel("mock-only", "http://127.0.0.1:" + server.getAddress().getPort(),
                    prompt.schema);
            String input = "[{\"cardId\":1,\"nameDesc\":\"{test}\"}]";
            var answer = model.call(prompt.system, input);
            assertThat(answer.json()).isEqualTo("{\"assignments\":[]}");
            assertThat(answer.inputTokens()).isEqualTo(17);
            assertThat(answer.outputTokens()).isEqualTo(8);
            var request = JsonMapper.builder().build().readTree(received.get());
            assertThat(request.at("/messages/1/content").asString()).isEqualTo(input);
            assertThat(request.at("/response_format/type").asString()).isEqualTo("json_schema");
            assertThat(request.at("/response_format/json_schema/strict").asBoolean()).isTrue();
            assertThat(request.at("/response_format/json_schema/schema/properties/assignments/type").asString())
                    .isEqualTo("array");
            assertThat(request.get("store").asBoolean()).isFalse();
        } finally {
            server.stop(0);
        }
    }
}
