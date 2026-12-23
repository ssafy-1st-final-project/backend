package com.travelcanvas.backend.model.service.constraint;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.ai.GmsResponses;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ConstraintModelTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void fingerprintsThePromptAndDeclaresAllConditionTypes() throws Exception {
        var prompt = new ConstraintPrompt();
        assertThat(prompt.hash(prompt.system)).matches("[0-9a-f]{64}")
                .isNotEqualTo(prompt.hash(prompt.system + "\n다시 확인한다."));
        var types = json.readTree(prompt.schema).at("/properties/constraints/items/properties/type/enum");
        assertThat(json.treeToValue(types, ConstraintType[].class)).containsExactlyInAnyOrder(ConstraintType.values());
        assertThat(prompt.schema).doesNotContain("MEAL_SLOT");
        assertThat(prompt.legacySchema).contains("MEAL_SLOT");
    }

    @Test
    void selectsOnlyTheRequestedProvidersModelsWithoutChangingProduction() throws Exception {
        var prompt = new ConstraintPrompt();
        var gms = ConstraintModel.openAi("mock", "http://127.0.0.1", AiProvider.GMS, prompt);
        var direct = ConstraintModel.openAi("mock", "http://127.0.0.1", AiProvider.OPENAI, prompt);
        assertThat(ConstraintModel.select(gms, "gpt-6.1-sol").name()).isEqualTo("gpt-6.1-sol");
        assertThat(ConstraintModel.select(gms, null)).isSameAs(gms);
        assertThat(ConstraintModel.select(gms, "gpt-6-luna")).isSameAs(gms);
        assertThat(ConstraintModel.select(direct, "gpt-6.2-sol")).isSameAs(direct);
        assertThatIllegalArgumentException().isThrownBy(() -> ConstraintModel.select(gms, "gpt-6.2-sol"));
        assertThatIllegalArgumentException().isThrownBy(() -> ConstraintModel.select(direct, "gpt-6.1-sol"));
        assertThatIllegalArgumentException().isThrownBy(() -> ConstraintModel.select(gms, "gpt-4o-mini"));
        assertThatIllegalArgumentException().isThrownBy(() -> ConstraintModel.select(gms, ""));
    }

    @ParameterizedTest
    @CsvSource({"gpt-6-luna,false", "gpt-6.1-sol,false", "gpt-6.1-sol,true"})
    void requestsStructuredResponsesAndResolvesTheLastDayLocally(String name, boolean legacy) throws Exception {
        var prompt = new ConstraintPrompt();
        String system = legacy ? "MEAL_SLOT" : prompt.system;
        String schema = legacy ? prompt.legacySchema : prompt.schema;
        var cards = List.of(new Input(7, "관광지", "마지막 날에 1시간 반", "도두봉"));
        String input = json.writeValueAsString(cards);
        String content = """
                {"constraints":[
                  {"cardId":7,"type":"DAY_PIN","params":{"day":-1},"sourceSpan":"마지막 날"},
                  {"cardId":7,"type":"DURATION","params":{"minutes":90},"sourceSpan":"1시간 반"}
                ]}
                """;
        var body = json.writeValueAsBytes(GmsResponses.completed(name, content, 17, 12));
        var received = new AtomicReference<String>();
        var authorization = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/gmsapi/api.openai.com/v1/responses", exchange -> {
            try (exchange) {
                received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/gmsapi/api.openai.com";
            var production = ConstraintModel.openAi("mock-only", baseUrl, AiProvider.GMS, prompt);
            var answer = ConstraintModel.select(production, name).call(system, input);
            var request = json.readTree(received.get());
            assertThat(production.name()).isEqualTo("gpt-6-luna");
            assertThat(authorization.get()).isEqualTo("Bearer mock-only");
            assertThat(request.get("model").asString()).isEqualTo(name);
            assertThat(request.get("instructions").asString()).isEqualTo(system);
            assertThat(request.at("/input/0/content").asString()).isEqualTo(input);
            assertThat(request.at("/text/format/type").asString()).isEqualTo("json_schema");
            assertThat(request.at("/text/format/strict").asBoolean()).isTrue();
            assertThat(request.at("/text/format/schema")).isEqualTo(json.readTree(schema));
            assertThat(request.get("max_output_tokens").asInt()).isEqualTo(ConstraintPrompt.MAX_OUTPUT);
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
