package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.travelcanvas.backend.config.InMemoryTracingConfig;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Candidate;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Request;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.ai.GmsResponses;
import com.travelcanvas.backend.model.service.constraint.ConstraintInterpreter;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompts;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import org.apache.commons.csv.CSVFormat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = {"AI_PROVIDER=GMS", "GMS_BUDGET_CREDITS=25000",
        "spring.datasource.url=jdbc:h2:mem:prompt_comparison;MODE=MySQL"})
@ActiveProfiles({"local", "test-db"})
@Import(InMemoryTracingConfig.class)
class PromptComparisonIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String NAME = "itinerary-conditions";
    private static final String LUNA = "gpt-6-luna";
    private static final String SOL = "gpt-6.1-sol";
    @TempDir static Path directory;
    @Autowired private BenchmarkService service;
    @Autowired private BenchmarkStore store;
    @Autowired private ConstraintInterpreter interpreter;
    @Autowired private ConstraintPrompt builtin;
    @Autowired private AiTracing tracing;
    @Autowired private InMemorySpanExporter spans;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockEndpoints mock;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("benchmark.directory", directory::toString);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class LocalConnections {
        @Bean
        MockEndpoints endpoints() throws IOException {
            return new MockEndpoints();
        }

        @Bean
        @Primary
        ConstraintPrompts localPrompts(ConstraintPrompt builtin, MockEndpoints mock) {
            return new ConstraintPrompts(builtin, NAME, Duration.ZERO, Duration.ofSeconds(2),
                    mock.url(), "local", "local");
        }

        @Bean
        ConstraintModel localModel(ConstraintPrompt builtin, MockEndpoints mock) {
            return ConstraintModel.openAi("local", mock.url(), AiProvider.GMS, builtin);
        }
    }

    @AfterEach
    void reset() {
        mock.requests.clear();
        mock.production.set(1);
        mock.failure = null;
        spans.reset();
    }

    @Test
    void pinsEachVersionAcrossEightFreshCallsAndJoinsRequestsCsvTracesAndCosts() throws Exception {
        var catalog = service.catalog();
        assertThat(catalog.model()).isEqualTo(LUNA);
        assertThat(catalog.estimates().get("INTERPRET")).isEqualByComparingTo("17");
        assertThat(catalog.productionVersion()).isEqualTo(1);
        assertThat(catalog.candidateVersion()).isEqualTo(2);
        assertThat(catalog.promptVersions()).containsExactly(9, 7, 2, 1);
        assertThat(mock.requests).isEmpty();

        var first = request(1);
        var baseline = service.start(first, null, false);
        var candidate = service.start(request(2), null, false);
        assertThat(baseline.runId()).isNotEqualTo(candidate.runId());
        assertThat(mock.requests).hasSize(8);
        assertRun(baseline, 1, 0, LUNA);
        assertRun(candidate, 2, 4, LUNA);
        assertThat(baseline.promptHash()).isNotEqualTo(candidate.promptHash());
        assertThat(baseline.items().getFirst().metrics()).containsEntry("delivered", 2.0)
                .containsEntry("expected_conditions", 3.0).containsEntry("matched_conditions", 2.0)
                .containsEntry("missing", 1.0).containsEntry("extra", 0.0).containsEntry("interpretation_f1", 0.8)
                .containsEntry("satisfied", 2.0).containsEntry("condition_satisfaction", 1.0)
                .containsEntry("reflected", 2.0).containsEntry("preference_satisfaction", 2.0 / 3);
        for (int i = 0; i < 4; i++) {
            assertThat(mock.requests.get(i).at("/input")).isEqualTo(mock.requests.get(i + 4).at("/input"));
        }
        service.start(first, null, true);
        for (var changed : List.of(first.toBuilder().promptVersion(2), first.toBuilder().repeats(1),
                first.toBuilder().scenarioIds(List.of("dev01", "dev03")), first.toBuilder().mode("FIXED"),
                first.toBuilder().provider("OPENAI"), first.toBuilder().estimatedCost(BigDecimal.ZERO))) {
            assertThatThrownBy(() -> service.start(changed.build(), null, false))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("새 실행 ID");
        }
        service.history();
        service.get(candidate.runId());
        service.csv(candidate.runId());
        assertThat(mock.requests).hasSize(8);

        // 모델이 받은 요청으로 운영 라벨 교체와 복구를 확인한다. 사용자 원문은 추적기로 내보내지 않는다.
        for (int version : List.of(1, 2, 1)) {
            mock.production.set(version);
            try (var trace = tracing.start("plan")) {
                var input = new Candidate(8, "관광지", "비공개 테스트 메모", 10L, "테스트 장소");
                var result = interpreter.interpret(0, List.of(input), 2, trace);
                assertThat(result.reason()).isNull();
                var run = version == 1 ? baseline : candidate;
                var actual = mock.requests.getLast();
                assertThat(actual.at("/instructions"))
                        .isEqualTo(mock.requests.get(version == 1 ? 0 : 4).at("/instructions"));
                assertThat(actual.at("/text/format")).isEqualTo(mock.requests.getFirst().at("/text/format"));
                assertThat(jdbc.queryForObject("SELECT prompt_hash FROM ai_call_log WHERE trace_id=?",
                        String.class, trace.traceId())).isEqualTo(run.promptHash());
            }
        }
        assertThat(mock.requests).hasSize(11);
        assertThat(spans.getFinishedSpanItems()).allSatisfy(span ->
                assertThat(span.getAttributes().toString()).doesNotContain("비공개 테스트 메모", "테스트 장소"));
    }

    @Test
    void comparesBothGmsModelsOnTheSamePromptWithoutChangingTheDefault() throws Exception {
        var catalog = service.catalog();
        assertThat(catalog.models()).extracting(option -> option.model()).containsExactly(LUNA, SOL);
        assertThat(catalog.models()).allSatisfy(option -> assertThat(option.estimatedCost())
                .isEqualByComparingTo(SOL.equals(option.model()) ? "60.64" : "17"));
        assertThat(BenchmarkService.quote(catalog, "LIVE", List.of("dev20"), 1, SOL))
                .isEqualByComparingTo("60.64");
        assertThat(mock.requests).isEmpty();

        var request = request(2).toBuilder().model(SOL).estimatedCost(new BigDecimal("242.56")).build();
        var sol = service.start(request, null, false);
        assertRun(sol, 2, 0, SOL);
        assertThat(service.start(request, null, false).model()).isEqualTo(SOL);
        assertThatThrownBy(() -> service.start(request.toBuilder().model(LUNA).build(), null, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(mock.requests).hasSize(4);

        var defaultRequest = request(2);
        var luna = service.start(defaultRequest.toBuilder().model(LUNA).build(), null, false);
        assertThat(service.start(defaultRequest, null, false).runId()).isEqualTo(luna.runId());
        assertRun(luna, 2, 4, LUNA);
        assertThat(mock.requests).hasSize(8);
        assertThat(sol.promptHash()).isEqualTo(luna.promptHash());
        assertThat(sol.settingsHash()).isNotEqualTo(luna.settingsHash());
        assertThat(sol.cost()).isEqualByComparingTo("6.16");
        assertThat(luna.cost()).isEqualByComparingTo("0.308");
        assertThat(service.catalog().model()).isEqualTo(LUNA);
    }

    @Test
    void runsSolAndLunaTogetherAndReleasesOnlyTheFinishedModel() throws Exception {
        var sol = request(2).toBuilder().model(SOL).estimatedCost(new BigDecimal("242.56")).build();
        var luna = request(2);
        var releaseSol = new CountDownLatch(1);
        var releaseLuna = new CountDownLatch(1);
        mock.gates = Map.of(SOL, releaseSol, LUNA, releaseLuna);
        try {
            service.start(sol, null, true);
            service.start(luna, null, true);
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(mock.requests).extracting(body -> body.at("/model").asString())
                            .containsExactlyInAnyOrder(SOL, LUNA));
            assertThat(service.history()).filteredOn(run -> "RUNNING".equals(run.status()))
                    .extracting(Run::runId).containsExactlyInAnyOrder(sol.requestId(), luna.requestId());
            for (var request : List.of(sol, luna)) {
                assertThat(service.start(request, null, true).status()).isEqualTo("RUNNING");
                var duplicate = request.toBuilder().requestId(UUID.randomUUID()).build();
                assertThatThrownBy(() -> service.start(duplicate, null, true)).isInstanceOf(IllegalStateException.class);
            }
            assertThatThrownBy(() -> service.resend(luna.requestId())).isInstanceOf(IllegalStateException.class);
            releaseLuna.countDown();
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                    assertThat(service.get(luna.requestId()).status()).isEqualTo("COMPLETED"));
            assertThat(service.get(sol.requestId()).status()).isEqualTo("RUNNING");
            assertThat(service.get(luna.requestId()).cost()).isEqualByComparingTo("0.308");
            assertThat(service.csv(luna.requestId())).contains(LUNA).doesNotContain(SOL);
            // Sol 응답을 기다리는 동안에도 끝난 Luna의 잠금만 다시 얻을 수 있다.
            await().atMost(Duration.ofSeconds(5)).until(() -> {
                try (var next = store.acquire(UUID.randomUUID(), "LIVE", "GMS", LUNA)) {
                    return next != null;
                }
            });
            assertThat(store.acquire(UUID.randomUUID(), "LIVE", "GMS", SOL)).isNull();
        } finally {
            releaseLuna.countDown();
            releaseSol.countDown();
            mock.gates = Map.of();
            await().atMost(Duration.ofSeconds(15)).until(() -> {
                try (var lease = store.acquire()) {
                    return lease != null;
                }
            });
        }
        assertThat(service.get(sol.requestId()).status()).isEqualTo("COMPLETED");
        assertThat(service.get(sol.requestId()).cost()).isEqualByComparingTo("6.16");
        assertThat(service.csv(sol.requestId())).contains(SOL).doesNotContain(LUNA);
        assertThat(mock.requests).hasSize(8);
    }

    @Test
    void rejectsUnknownModelsStalePricesAndModelSelectionForFixedRunsBeforeCharging() {
        for (var invalid : List.of(request(2).toBuilder().model("gpt-6.2-sol").build(),
                request(2).toBuilder().model("gpt-4o-mini").estimatedCost(new BigDecimal("90")).build(),
                request(2).toBuilder().model(SOL).build(),
                request(2).toBuilder().model(SOL).estimatedCost(new BigDecimal("1360")).build(),
                request(2).toBuilder().model(LUNA).estimatedCost(new BigDecimal("242.56")).build(),
                request(2).toBuilder().mode("FIXED").promptVersion(null).model(SOL)
                        .estimatedCost(BigDecimal.ZERO).build())) {
            assertThatThrownBy(() -> service.start(invalid, null, false))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE eval_run_id=?",
                    Integer.class, invalid.requestId().toString())).isZero();
        }
        assertThat(mock.requests).isEmpty();
    }

    private void assertRun(Run run, int version, int offset, String model) throws Exception {
        assertThat(run.status()).as("중단 사유 %s", run.reason()).isEqualTo("COMPLETED");
        assertThat(run.model()).isEqualTo(model);
        assertThat(run.estimatedCost()).isEqualByComparingTo(SOL.equals(model) ? "242.56" : "68");
        assertThat(run.promptName()).isEqualTo(NAME);
        assertThat(run.promptSource()).isEqualTo("LANGFUSE");
        assertThat(run.promptVersion()).isEqualTo(version);
        assertThat(run.items()).extracting("traceId").hasSize(4).doesNotHaveDuplicates();
        var csv = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get();
        try (var parser = csv.parse(new java.io.StringReader(service.csv(run.runId())))) {
            var rows = parser.getRecords();
            assertThat(rows).hasSize(4);
            for (int i = 0; i < rows.size(); i++) {
                var row = rows.get(i);
                var item = run.items().get(i);
                var body = mock.requests.get(offset + i);
                assertThat(body.at("/model").asString()).isEqualTo(model);
                var system = body.at("/instructions").asString();
                assertThat(system).startsWith("지시문 " + version).doesNotContain("{{TIME_WINDOWS}}");
                var schema = body.at("/text/format/schema");
                assertThat(schema).isEqualTo(JSON.readTree(builtin.getSchema()));
                var payload = body.at("/input/0/content").asString();
                assertThat(payload).doesNotContain("fixedResponse", "answers", "placeId");
                if ("dev01".equals(item.scenarioId())) {
                    assertThat(JSON.readTree(payload).size()).isEqualTo(4);
                    assertThat(payload).doesNotContain("제주시청 근처 국밥");
                }
                assertThat(run.promptHash()).isEqualTo(builtin.hash(system)).isEqualTo(item.promptHash());
                assertThat(item.model()).isEqualTo(model);
                assertThat(JSON.readTree(store.interpretation(run.runId(), item)).at("/model").asString())
                        .isEqualTo(model);
                assertThat(row.get("model")).isEqualTo(model);
                assertThat(row.get("prompt_hash")).isEqualTo(run.promptHash());
                assertThat(row.get("prompt_name")).isEqualTo(NAME);
                assertThat(row.get("prompt_source")).isEqualTo("LANGFUSE");
                assertThat(row.get("prompt_version")).isEqualTo(Integer.toString(version));
                assertThat(row.get("run_id")).isEqualTo(run.runId().toString());
                assertThat(row.get("trace_id")).isEqualTo(item.traceId());
                assertThat(item.cost()).isEqualByComparingTo(SOL.equals(model) ? "1.54" : "0.077")
                        .isEqualByComparingTo(row.get("cost"));
                assertThat(jdbc.queryForObject("""
                        SELECT est_cost_credits FROM ai_call_log WHERE trace_id=? AND eval_run_id=?
                        AND prompt_name=? AND prompt_version=? AND prompt_hash=? AND prompt_source='LANGFUSE'
                        AND provider='GMS' AND model=?
                        """, BigDecimal.class, item.traceId(), run.runId().toString(), NAME, version,
                        run.promptHash(), model))
                        .isEqualByComparingTo(item.cost());
                var span = spans.getFinishedSpanItems().stream().filter(entry ->
                        entry.getTraceId().equals(item.traceId()) && entry.getName().equals("INTERPRET"))
                        .findFirst().orElseThrow().getAttributes();
                assertThat(span.get(AttributeKey.stringKey("gen_ai.request.model"))).isEqualTo(model);
                assertThat(span.get(AttributeKey.stringKey("langfuse.trace.metadata.run_id")))
                        .isEqualTo(run.runId().toString());
                assertThat(span.get(AttributeKey.longKey("langfuse.observation.prompt.version"))).isEqualTo(version);
                assertThat(span.get(AttributeKey.stringKey("langfuse.observation.prompt.name"))).isEqualTo(NAME);
                assertThat(span.get(AttributeKey.stringKey("langfuse.observation.metadata.prompt_hash")))
                        .isEqualTo(run.promptHash());
                assertThat(span.get(AttributeKey.stringKey("langfuse.observation.input"))).isEqualTo(payload);
            }
        }
    }

    @Test
    void legacyAndCurrentResponseFormatsYieldTheSameVisitWindowWithDifferentSettings() throws IOException {
        var old = service.start(request(9), null, false);
        var current = service.start(request(1), null, false);
        assertThat(old.status()).isEqualTo("COMPLETED");
        assertThat(current.status()).isEqualTo("COMPLETED");
        assertThat(mock.requests.getFirst().at("/text/format/schema").toString()).contains("MEAL_SLOT");
        assertThat(mock.requests.getLast().at("/text/format/schema").toString()).doesNotContain("MEAL_SLOT");
        assertThat(old.settingsHash()).isNotEqualTo(current.settingsHash());
        var expected = current.items().getFirst().detail().extracted();
        assertThat(expected).extracting("type").containsExactly("DURATION", "TIME_WINDOW");
        assertThat(old.items().getFirst().detail().extracted()).isEqualTo(expected);
    }

    @Test
    void evaluatesAnUnlabelledVersionEvenWhenBothLabelsAreAbsent() throws Exception {
        mock.failure = "NO_LABELS";
        var catalog = service.catalog();
        assertThat(catalog.productionVersion()).isNull();
        assertThat(catalog.candidateVersion()).isNull();
        assertThat(catalog.promptVersions()).containsExactly(9, 7, 2, 1);
        assertThat(mock.requests).isEmpty();
        var run = service.start(request(7), null, false);
        assertThat(run.status()).isEqualTo("COMPLETED");
        assertThat(mock.requests).hasSize(4);
        assertRun(run, 7, 0, LUNA);
    }

    @Test
    void keepsVerifiedLabelVersionsWhenListingIsUnavailable() {
        mock.failure = "NO_LIST";
        assertThat(service.catalog().promptVersions()).containsExactly(2, 1);
        assertThat(mock.requests).isEmpty();
    }

    @Test
    void unverifiedVersionsNeverReachTheModel() throws IOException {
        for (int version : List.of(3, 4, 5)) {
            var run = service.start(request(version), null, false);
            assertThat(run.reason()).isEqualTo("PROMPT_UNAVAILABLE");
            assertThat(run.promptVersion()).isNull();
            assertThat(run.cost()).isZero();
            assertThat(run.items()).allMatch(item -> "STOPPED".equals(item.status()));
        }
        assertThat(service.start(request(6), null, false).reason()).isEqualTo("PROMPT_CONTAINS_EXAMPLE");
        assertThat(mock.requests).isEmpty();
    }

    @Test
    void unknownUsageStopsAllScenariosBeforeNextPaidCall() throws IOException {
        mock.failure = "UNKNOWN_USAGE";
        var request = request(1);
        var run = service.start(request, null, false);
        assertThat(run.status()).isEqualTo("STOPPED");
        assertThat(run.reason()).isEqualTo("UNKNOWN_USAGE");
        assertThat(run.items().getFirst().cost()).isPositive();
        assertThat(run.items().subList(1, 4)).allMatch(item -> "STOPPED".equals(item.status()));
        assertThat(service.start(request, null, false).cost()).isEqualByComparingTo(run.cost());
        assertThat(mock.requests).hasSize(1);
    }

    @Test
    void evidenceFailureSkipsOnlyTheRemainingRepeatsOfThatScenario() throws IOException {
        mock.failure = "EVIDENCE_LIMIT";
        var request = request(1).toBuilder().repeats(3).estimatedCost(new BigDecimal("102")).build();
        var run = service.start(request, null, false);
        assertThat(run.status()).isEqualTo("FAILED");
        assertThat(run.reason()).isNull();
        assertThat(run.items()).extracting(item -> item.status())
                .containsExactly("FAILED", "STOPPED", "STOPPED", "COMPLETED", "COMPLETED", "COMPLETED");
        var failed = run.items().getFirst();
        assertThat(failed.reason()).isEqualTo("EVIDENCE_LIMIT");
        assertThat(failed.cost()).isPositive();
        assertThat(failed.metrics()).containsEntry("unsupported_evidence_rate", 0.5);
        assertThat(run.items().subList(1, 3)).allSatisfy(item -> {
            assertThat(item.scenarioId()).isEqualTo("dev01");
            assertThat(item.reason()).isEqualTo("SCENARIO_EVIDENCE_LIMIT");
            assertThat(item.cost()).isZero();
            assertThat(item.traceId()).isNull();
            assertThat(item.scores()).isEmpty();
        });
        assertThat(run.items().subList(3, 6)).allMatch(item -> "dev02".equals(item.scenarioId()));
        assertThat(run.cost()).isEqualByComparingTo("0.308");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE eval_run_id=?",
                Integer.class, run.runId().toString())).isEqualTo(4);
        var archived = store.archived(run.runId());
        assertThat(archived.status()).isEqualTo(run.status());
        assertThat(archived.items().get(1).reason()).isEqualTo("SCENARIO_EVIDENCE_LIMIT");
        var reopened = service.start(request, null, false);
        assertThat(reopened.items().get(1).reason()).isEqualTo("SCENARIO_EVIDENCE_LIMIT");
        assertThat(reopened.cost()).isEqualByComparingTo(run.cost());
        assertThat(mock.requests).hasSize(4);
    }

    private Request request(int version) {
        return Request.builder().requestId(UUID.randomUUID()).mode("LIVE").provider("GMS")
                .promptVersion(version).repeats(2).scenarioIds(List.of("dev01", "dev02"))
                .estimatedCost(new BigDecimal("68")).build();
    }

    /** 양쪽 HTTP 경계를 로컬로 제한한다. 모델은 합성 예시의 고정된 두 조건만 응답한다. */
    static final class MockEndpoints implements AutoCloseable {
        private final JsonNode firstExample = JSON.readTree(
                JSON.writeValueAsString(new DevDataset(JSON).scenario("dev01").inputs()));
        final HttpServer server;
        final AtomicInteger production = new AtomicInteger(1);
        final List<JsonNode> requests = new CopyOnWriteArrayList<>();
        volatile Map<String, CountDownLatch> gates = Map.of();
        volatile String failure;

        MockEndpoints() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Thread.ofVirtual()::start);
            server.createContext("/api/public/v2/prompts", this::list);
            server.createContext("/api/public/v2/prompts/" + NAME, this::prompt);
            server.createContext("/v1/responses", this::model);
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        private void list(HttpExchange exchange) throws IOException {
            boolean valid = "GET".equals(exchange.getRequestMethod())
                    && ("name=" + NAME).equals(exchange.getRequestURI().getQuery());
            respond(exchange, valid && !"NO_LIST".equals(failure) ? 200 : 503, Map.of("data", List.of(
                    Map.of("name", "other", "versions", List.of(11)),
                    Map.of("name", NAME, "versions", List.of(1, 7, 2, 9, 9, 0, -1, 1.5, "8")))));
        }

        private void prompt(HttpExchange exchange) throws IOException {
            var query = exchange.getRequestURI().getQuery();
            if (query.startsWith("label=") && "NO_LABELS".equals(failure)) {
                respond(exchange, 404, Map.of());
                return;
            }
            int version = switch (query) {
                case "label=production" -> production.get();
                case "label=candidate" -> 2;
                default -> Integer.parseInt(query.substring("version=".length()));
            };
            var template = switch (version) {
                case 4 -> "변수 없음";
                case 6 -> "dev01 {{TIME_WINDOWS}}";
                case 9 -> "기존 지시문 MEAL_SLOT {{TIME_WINDOWS}}";
                default -> "지시문 " + version + " {{TIME_WINDOWS}}";
            };
            respond(exchange, version == 3 ? 404 : 200, Map.of("name", NAME, "type", "text",
                    "version", version == 5 ? 1 : version, "prompt", template,
                    "labels", version == 7 ? List.of()
                            : List.of(version == production.get() ? "production" : "candidate")));
        }

        private void model(HttpExchange exchange) throws IOException {
            var body = JSON.readTree(exchange.getRequestBody().readAllBytes());
            requests.add(body);
            var gate = gates.get(body.at("/model").asString());
            if (gate != null) {
                try {
                    if (!gate.await(25, TimeUnit.SECONDS)) {
                        throw new IOException("모의 모델 응답 대기 시간 초과");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IOException(ex);
                }
            }
            production.set(2);
            String content = """
                    {"constraints":[
                        {"cardId":1,"type":"DURATION","params":{"minutes":75},"sourceSpan":"75분"},
                        {"cardId":2,"type":"TIME_WINDOW","params":{"start":"11:00","end":"14:00"},
                         "sourceSpan":"점심 식사"}
                    ]}
                    """;
            if (body.at("/instructions").asString().contains("MEAL_SLOT")) {
                content = content.replace("\"TIME_WINDOW\",\"params\":{\"start\":\"11:00\",\"end\":\"14:00\"}",
                        "\"MEAL_SLOT\",\"params\":{\"slot\":\"LUNCH\"}");
            }
            var payload = body.at("/input/0/content").asString();
            if (!firstExample.equals(JSON.readTree(payload))) {
                content = "{\"constraints\":[]}";
            }
            if ("EVIDENCE_LIMIT".equals(failure)) {
                content = content.replace("75분", "원문에 없음");
            }
            int output = "UNKNOWN_USAGE".equals(failure) ? 0 : 12;
            respond(exchange, 200, GmsResponses.completed(body.at("/model").asString(), content, 17, output));
        }

        private void respond(HttpExchange exchange, int code, Object value) throws IOException {
            try (exchange) {
                var data = JSON.writeValueAsBytes(value);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(code, data.length);
                exchange.getResponseBody().write(data);
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
