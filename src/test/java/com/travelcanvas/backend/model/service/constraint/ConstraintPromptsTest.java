package com.travelcanvas.backend.model.service.constraint;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpServer;
import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.dao.AiCallMapper.Call;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Candidate;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.ai.AiModel.Answer;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import static io.opentelemetry.api.common.AttributeKey.longKey;
import static io.opentelemetry.api.common.AttributeKey.stringKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConstraintPromptsTest {
    private static final String NAME = "itinerary-conditions";
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private final JsonMapper json = JsonMapper.builder().build();
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private HttpServer server;
    private ConstraintPrompt builtin;
    private String base;
    private volatile String body;
    private volatile boolean stall;

    @BeforeEach
    void start() throws Exception {
        builtin = new ConstraintPrompt();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/public/v2/prompts/" + NAME, exchange -> {
            try (exchange) {
                queries.add(exchange.getRequestURI().getQuery());
                if (!"GET".equals(exchange.getRequestMethod())
                        || !"Basic cGs6c2s=".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401, -1);
                } else if (body == null) {
                    exchange.sendResponseHeaders(404, -1);
                } else {
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, bytes.length);
                    if (stall) {
                        try {
                            release.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    exchange.getResponseBody().write(bytes);
                }
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        release.countDown();
        server.stop(0);
    }

    private ConstraintPrompts prompts(Duration ttl) {
        return new ConstraintPrompts(builtin, NAME, ttl, TIMEOUT, base, "pk", "sk");
    }

    private void respond(int version, String label, String prompt) {
        body = json.writeValueAsString(Map.of("name", NAME, "type", "text", "version", version,
                "labels", List.of(label), "prompt", prompt));
    }

    @Test
    void deployAndRollbackOnlyAffectNewAnalysesAndNeverChangeTheResponseFormat() throws Exception {
        String template = new ClassPathResource(ConstraintPrompt.FILE).getContentAsString(StandardCharsets.UTF_8);
        try (var prompts = prompts(Duration.ZERO)) {
            respond(1, "production", template);
            var first = prompts.production();
            assertThat(first.version()).isEqualTo(1);
            assertThat(first.source()).isEqualTo("LANGFUSE");
            assertThat(first.system()).isEqualTo(builtin.system);
            assertThat(first.schema()).isEqualTo(builtin.schema);
            assertThat(first.hash()).isEqualTo(prompts.builtin().hash());
            respond(2, "production", template + "\n변경");
            var next = prompts.production();
            assertThat(next.version()).isEqualTo(2);
            assertThat(next.system()).endsWith("변경").doesNotContain("{{TIME_WINDOWS}}");
            assertThat(next.hash()).isNotEqualTo(first.hash());
            assertThat(next.schema()).isEqualTo(first.schema());
            respond(1, "production", template);
            assertThat(prompts.production()).isEqualTo(first);
            assertThat(queries).containsExactly("label=production", "label=production", "label=production");
        }
    }

    @Test
    void keepsTheOriginalTableAndSchemaForExistingMealSlotPrompts() throws Exception {
        var template = new ClassPathResource("prompts/interpret-v1.txt").getContentAsString(StandardCharsets.UTF_8);
        try (var prompts = prompts(Duration.ZERO)) {
            respond(1, "production", template);
            var previous = prompts.production();
            assertThat(previous.system()).contains("MEAL_SLOT").doesNotContain("점심 11:00~14:00");
            assertThat(previous.schema()).contains("MEAL_SLOT");
            assertThat(previous.hash()).isEqualTo(builtin.hash(previous.system()));
            assertThat(previous.append("재시도").schema()).isEqualTo(previous.schema());
            assertThat(prompts.builtin().schema()).doesNotContain("MEAL_SLOT");
        }
    }

    @Test
    void cacheNeverSubstitutesForTheSelectedVersion() {
        try (var prompts = prompts(Duration.ofMinutes(1))) {
            respond(1, "production", "기준 {{TIME_WINDOWS}}");
            var first = prompts.production();
            respond(2, "candidate", "후보 {{TIME_WINDOWS}}");
            assertThat(prompts.label("candidate")).isEqualTo(prompts.evaluation(2));
            assertThat(prompts.production()).isSameAs(first);
            assertThatIllegalArgumentException().isThrownBy(() -> prompts.evaluation(1));
            assertThatIllegalArgumentException().isThrownBy(() -> prompts.label("production"));
            assertThatIllegalArgumentException().isThrownBy(() -> prompts.label("other"));
            respond(3, "latest", "임시 초안 {{TIME_WINDOWS}}");
            assertThat(prompts.evaluation(3).version()).isEqualTo(3);
            assertThat(prompts.production()).isSameAs(first);
            assertThat(queries).containsExactly("label=production", "label=candidate", "version=2",
                    "version=1", "label=production", "version=3");
        }
    }

    @Test
    void rejectsInvalidTemplatesAndUsesOnlyTheLastValidatedProductionCopyOnFailure() {
        try (var prompts = prompts(Duration.ZERO)) {
            assertThat(prompts.production()).isSameAs(prompts.builtin());
            assertThatIllegalArgumentException().isThrownBy(() -> prompts.evaluation(1));
            respond(1, "production", "기준 {{TIME_WINDOWS}}");
            var first = prompts.production();
            respond(2, "candidate", "후보 {{TIME_WINDOWS}}");
            prompts.evaluation(2);
            for (String text : List.of("", "시간대 없음", "변수 {{TIME_WINDOWS}} {{UNKNOWN}}", "{{TIME_WINDOWS}}")) {
                respond(2, "production", text);
                assertThatIllegalArgumentException().isThrownBy(() -> prompts.evaluation(2));
                var fallback = prompts.production();
                assertThat(fallback.version()).isEqualTo(1);
                assertThat(fallback.source()).isEqualTo("LAST_GOOD");
                assertThat(fallback.hash()).isEqualTo(first.hash());
            }
            respond(2, "production", "지시문 {{TIME_WINDOWS}}");
            String valid = body;
            for (String invalid : List.of(valid.replace("text", "chat"), valid.replace(NAME, "other"), "{", "")) {
                body = invalid;
                assertThat(prompts.production().version()).isEqualTo(1);
                assertThatIllegalArgumentException().isThrownBy(() -> prompts.evaluation(2));
            }
            body = null;
            assertThat(prompts.production().hash()).isEqualTo(first.hash());
        }
    }

    @Test
    void aMissingKeyNeverSendsARequest() {
        for (String key : List.of("pk", "")) {
            String secret = key.isEmpty() ? "sk" : "";
            try (var prompts = new ConstraintPrompts(builtin, NAME, Duration.ZERO, TIMEOUT, base, key, secret)) {
                assertThat(prompts.production().source()).isEqualTo("BUILTIN");
                assertThat(prompts.production().version()).isNull();
                assertThatIllegalArgumentException().isThrownBy(() -> prompts.evaluation(1));
                assertThatIllegalArgumentException().isThrownBy(() -> prompts.label("candidate"));
                assertThatIllegalArgumentException().isThrownBy(prompts::versions);
            }
        }
        assertThat(queries).isEmpty();
    }

    @Test
    void aStalledResponseDoesNotBlockAnalysisOrAllowAnUnverifiedEvaluation() {
        respond(1, "production", "기준 {{TIME_WINDOWS}}");
        stall = true;
        try (var prompts = new ConstraintPrompts(builtin, NAME, Duration.ZERO, Duration.ofMillis(250),
                base, "pk", "sk")) {
            assertThat(prompts.production()).isSameAs(prompts.builtin());
            assertThatIllegalArgumentException().isThrownBy(() -> prompts.evaluation(1));
            assertThat(queries).contains("label=production");
        }
    }

    @Test
    void retryPinsVersionButHashesItsOwnMessageAndNeverExportsMemberText() {
        var spans = InMemorySpanExporter.create();
        var provider = SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(spans)).build();
        var calls = mock(AiCallMapper.class);
        when(calls.totalCost("OPENAI")).thenReturn(BigDecimal.ZERO);
        doAnswer(invocation -> {
            invocation.<Call>getArgument(0).setId(1L);
            return null;
        }).when(calls).reserve(any());
        var model = mock(ConstraintModel.class);
        when(model.name()).thenReturn("test");
        try (var prompts = prompts(Duration.ZERO); var tracing = new AiTracing(provider);
             var trace = tracing.start("plan")) {
            respond(1, "production", "기준 {{TIME_WINDOWS}}");
            when(model.call(anyString(), anyString())).thenAnswer(invocation -> {
                respond(2, "production", "후보 {{TIME_WINDOWS}}");
                assertThat(prompts.production().version()).isEqualTo(2);
                return new Answer("{}", 10, 1);
            }).thenReturn(new Answer("{\"constraints\":[]}", 10, 2));
            var interpreter = new ConstraintInterpreter(Optional.of(model), new ConstraintValidator(json), prompts,
                    new AiCallRunner(calls, AiProvider.OPENAI, BigDecimal.ONE), json);
            var inputs = List.of(new Candidate(1, "음식·카페", "회원 원문", 10L, "회원 장소"));
            assertThat(interpreter.interpret(1, inputs, 2, trace).reason()).isNull();
            var messages = ArgumentCaptor.forClass(String.class);
            verify(model, times(2)).call(messages.capture(), anyString());
            var attempts = ArgumentCaptor.forClass(Call.class);
            verify(calls, times(2)).reserve(attempts.capture());
            var systems = messages.getAllValues();
            assertThat(systems.getLast()).startsWith(systems.getFirst()).isNotEqualTo(systems.getFirst());
            assertThat(attempts.getAllValues()).extracting(Call::getPromptHash)
                    .containsExactly(builtin.hash(systems.getFirst()), builtin.hash(systems.getLast()));
            assertThat(attempts.getAllValues()).extracting(Call::getPromptVersion).containsOnly(1);
            assertThat(spans.getFinishedSpanItems()).filteredOn(span -> "INTERPRET".equals(span.getName()))
                    .hasSize(2).allSatisfy(span -> {
                        var attrs = span.getAttributes();
                        assertThat(attrs.get(stringKey("langfuse.observation.prompt.name"))).isEqualTo(NAME);
                        assertThat(attrs.get(longKey("langfuse.observation.prompt.version"))).isEqualTo(1L);
                        assertThat(attrs.get(stringKey("langfuse.observation.metadata.prompt_source")))
                                .isEqualTo("LANGFUSE");
                        assertThat(attrs.toString()).doesNotContain("회원", "기준", "constraints", "이전 응답");
                    });
        }
    }
}
