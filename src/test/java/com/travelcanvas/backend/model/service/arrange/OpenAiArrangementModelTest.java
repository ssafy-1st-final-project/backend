package com.travelcanvas.backend.model.service.arrange;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.ai.GmsResponses;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiArrangementModelTest {

    @ParameterizedTest
    @EnumSource(AiProvider.class)
    void usesOnlyTheLocalMockAndRequestsStructuredOutputWithoutStorage(AiProvider provider) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var received = new AtomicReference<String>();
        var authorization = new AtomicReference<String>();
        boolean gms = provider == AiProvider.GMS;
        String path = gms ? "/gmsapi/api.openai.com/v1/responses" : "/v1/chat/completions";
        var json = JsonMapper.builder().build();
        server.createContext(path, exchange -> {
            try (exchange) {
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                var body = gms ? json.writeValueAsBytes(GmsResponses.completed("{\"assignments\":[]}", 17, 8)) : """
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
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort()
                    + URI.create(provider.getBaseUrl()).getPath();
            var model = ArrangementModel.openAi("mock-only", baseUrl, provider, prompt);
            String input = "[{\"cardId\":1,\"nameDesc\":\"{test}\"}]";
            var answer = model.call(prompt.system, input);
            assertThat(answer.json()).isEqualTo("{\"assignments\":[]}");
            assertThat(answer.inputTokens()).isEqualTo(17);
            assertThat(answer.outputTokens()).isEqualTo(8);
            var request = json.readTree(received.get());
            assertThat(authorization.get()).isEqualTo("Bearer mock-only");
            assertThat(request.get("model").asString()).isEqualTo(model.name());
            assertThat(request.at(gms ? "/instructions" : "/messages/0/content").asString()).isEqualTo(prompt.system);
            assertThat(request.at(gms ? "/input/0/content" : "/messages/1/content").asString()).isEqualTo(input);
            assertThat(request.at(gms ? "/text/format/type" : "/response_format/type").asString())
                    .isEqualTo("json_schema");
            var format = request.at(gms ? "/text/format" : "/response_format/json_schema");
            assertThat(format.get("strict").asBoolean()).isTrue();
            assertThat(format.get("schema")).isEqualTo(json.readTree(prompt.schema));
            assertThat(request.get(gms ? "max_output_tokens" : "max_completion_tokens").asInt())
                    .isEqualTo(OpenAiArrangementModel.MAX_OUTPUT);
            assertThat(request.get("store").asBoolean()).isFalse();
        } finally {
            server.stop(0);
        }
    }
}
