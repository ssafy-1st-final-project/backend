package com.travelcanvas.backend.model.service.constraint;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ConstraintModelTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void fingerprintsThePromptAndDeclaresAllConditionTypes() throws Exception {
        var prompt = new ConstraintPrompt();
        assertThat(prompt.hash(prompt.system)).matches("[0-9a-f]{64}")
                .isNotEqualTo(prompt.hash(prompt.system + "\n다시 확인한다."));
        var types = json.readTree(prompt.schema).at("/properties/constraints/items/properties/type/enum");
        assertThat(json.treeToValue(types, ConstraintType[].class)).containsExactlyInAnyOrder(ConstraintType.values());
    }

    @Test
    void requestsStructuredOutputAndResolvesTheLastDayLocally() throws Exception {
        var prompt = new ConstraintPrompt();
        var cards = List.of(new Input(7, "관광지", "마지막 날에 1시간 반", "도두봉"));
        String input = json.writeValueAsString(cards);
        String content = """
                {"constraints":[
                  {"cardId":7,"type":"DAY_PIN","params":{"day":-1},"sourceSpan":"마지막 날"},
                  {"cardId":7,"type":"DURATION","params":{"minutes":90},"sourceSpan":"1시간 반"}
                ]}
                """;
        var body = """
                {"id":"mock","created":1,"model":"mock","object":"chat.completion",
                 "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":%s}}],
                 "usage":{"prompt_tokens":17,"completion_tokens":12,"total_tokens":29}}
                """.formatted(json.writeValueAsString(content)).getBytes(StandardCharsets.UTF_8);
        var received = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/gmsapi/api.openai.com/v1/chat/completions", exchange -> {
            try (exchange) {
                received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            var model = ConstraintModel.openAi("mock-only", baseUrl + "/gmsapi/api.openai.com", "gpt-4o-mini", prompt);
            var answer = model.call(prompt.system, input);
            var request = json.readTree(received.get());
            assertThat(request.get("model").asString()).isEqualTo("gpt-4o-mini");
            assertThat(request.at("/messages/1/content").asString()).isEqualTo(input);
            assertThat(request.at("/response_format/type").asString()).isEqualTo("json_schema");
            assertThat(request.at("/response_format/json_schema/strict").asBoolean()).isTrue();
            assertThat(request.at("/response_format/json_schema/schema")).isEqualTo(json.readTree(prompt.schema));
            assertThat(request.get("store").asBoolean()).isFalse();
            assertThat(answer.inputTokens()).isEqualTo(17);
            assertThat(answer.outputTokens()).isEqualTo(12);
            assertThat(new ConstraintValidator(json).validate(answer.json(), cards, 3)).containsExactly(
                    new Condition("DAY_PIN", 7, Map.of("day", 3), "마지막 날"),
                    new Condition("DURATION", 7, Map.of("minutes", 90), "1시간 반"));
        } finally {
            server.stop(0);
        }
    }
}
