package com.travelcanvas.backend.model.service.benchmark;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.travelcanvas.backend.model.dao.BenchmarkCallMapper;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Request;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.benchmark.arrange.ArrangementBenchmark;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanBenchmark;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles({"local", "test-db"})
class BenchmarkServiceTest {
    @Autowired private JsonMapper json;
    @Autowired private DevDataset dataset;
    @Autowired private ArrangementBenchmark arrangement;
    @Autowired private PlanBenchmark plan;
    @Autowired private AiCallRunner budget;
    @Autowired private AiTracing tracing;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BenchmarkCallMapper ledger;

    private BenchmarkService service(Path temp) {
        var store = new BenchmarkStore(temp.toString(), json);
        var worker = new BenchmarkWorker(dataset, store, arrangement, plan, ledger, tracing,
                new BenchmarkScores(null, ""), json);
        return new BenchmarkService(store, worker, dataset, budget, Optional.empty());
    }

    private Request request(String mode, List<String> ids, List<String> methods, BigDecimal cost) {
        return Request.builder().requestId(UUID.randomUUID()).mode(mode).provider(budget.provider().name())
                .scenarioIds(ids).methods(methods).estimatedCost(cost).build();
    }

    @Test
    void runsAllMethodsAndReopensWithoutBillingOrChangingBoards(@TempDir Path temp) throws Exception {
        var runner = service(temp);
        var before = state();
        var catalog = runner.catalog();
        var ids = List.of("dev01", "dev02", "dev03");
        var fixed = request("FIXED", ids, catalog.methods(), BigDecimal.ZERO);
        var result = runner.start(fixed, null, false);
        assertThat(result.items()).hasSize(18).allSatisfy(item -> {
            assertThat(item.status()).as(item.scenarioId() + item.method() + item.reason()).isEqualTo("COMPLETED");
            assertThat(item.cost()).isEqualByComparingTo("0");
            assertThat(item.traceId()).hasSize(32);
            assertThat(item.scores()).isNotEmpty();
        });
        assertThat(result.summary()).hasSize(6);
        var reopened = service(temp);
        var duplicate = reopened.start(fixed, null, true);
        assertThat(duplicate.items()).isEqualTo(result.items());
        assertThat(reopened.history()).hasSize(1);
        assertThat(BenchmarkCsv.render(duplicate))
                .isEqualTo(Files.readString(temp.resolve("results/" + result.runId() + ".csv")));
        var replay = request("REPLAY", ids, List.of("A2", "G0", "A0"), BigDecimal.ZERO);
        var again = reopened.start(replay, result.runId(), false);
        assertThat(again.status()).isEqualTo("COMPLETED");
        for (var row : again.items()) {
            var original = result.items().stream().filter(it -> it.scenarioId().equals(row.scenarioId())
                    && it.method().equals(row.method())).findFirst().orElseThrow();
            assertThat(row.scheduleHash()).isEqualTo(original.scheduleHash());
            if ("A2".equals(row.method())) {
                assertThat(row.interpretationTraceId()).isNotBlank().isEqualTo(original.interpretationTraceId());
            }
        }
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void scoresEveryDevFixtureWithoutExternalCalls(@TempDir Path temp) throws Exception {
        var runner = service(temp);
        var ids = dataset.scenarios().stream().map(DevScenario::id).toList();
        var req = request("FIXED", ids, runner.catalog().methods(), BigDecimal.ZERO);
        var before = state();
        var result = runner.start(req, null, false);
        assertThat(result.items()).hasSize(120).allSatisfy(row -> {
            assertThat(row.status()).as(row.scenarioId() + row.method()).isIn("COMPLETED", "FAILED");
            if ("FAILED".equals(row.status())) {
                assertThat(row.reason()).as(row.scenarioId() + row.method()).isEqualTo("CONFLICT");
            }
        });
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void rejectsForeignInputAndChargesSharedInterpretationOnceInQuote(@TempDir Path temp) throws Exception {
        var runner = service(temp);
        var catalog = runner.catalog();
        var ids = List.of("dev01");
        var price = BenchmarkService.quote(catalog, "LIVE", ids, List.of("A4", "A2"));
        assertThat(price).isEqualByComparingTo(catalog.estimates().get("A4").add(catalog.estimates().get("INTERPRET")));
        var live = request("LIVE", ids, List.of("A4", "A2"), price);
        var stopped = runner.start(live, null, false);
        assertThat(stopped.reason()).isEqualTo("AI_DISABLED");
        assertThat(stopped.items()).allMatch(row -> "STOPPED".equals(row.status()));
        for (var invalid : List.of("dev21", "../dev01", "board")) {
            var req = request("FIXED", List.of(invalid), List.of("G0"), BigDecimal.ZERO);
            assertThatThrownBy(() -> runner.start(req, null, false)).isInstanceOf(IllegalArgumentException.class);
        }
        var wrong = request("LIVE", ids, List.of("A4"), BigDecimal.ZERO);
        assertThatThrownBy(() -> runner.start(wrong, null, false)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void neverRetriesAnInterruptedItemOrOverwritesAnActiveJob(@TempDir Path temp) throws Exception {
        var store = new BenchmarkStore(temp.toString(), json);
        var runner = service(temp);
        var req = request("FIXED", List.of("dev01"), List.of("G0", "A0"), BigDecimal.ZERO);
        var done = runner.start(req, null, false);
        var interrupted = done.items().getLast().toBuilder().status("RUNNING").build();
        store.save(BenchmarkWorker.replace(done, interrupted).toBuilder().status("RUNNING").build());
        try (var lease = store.acquire()) {
            assertThat(lease).isNotNull();
            assertThat(runner.get(req.requestId()).status()).isEqualTo("RUNNING");
        }
        var recovered = runner.start(req, null, false);
        assertThat(recovered.reason()).isEqualTo("INTERRUPTED");
        assertThat(recovered.items().getFirst().traceId()).isEqualTo(done.items().getFirst().traceId());
        assertThat(recovered.items().getLast().status()).isEqualTo("STOPPED");
    }

    private List<Integer> state() {
        return List.of(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log", Integer.class),
                jdbc.queryForObject("SELECT COUNT(*) FROM itinerary", Integer.class),
                jdbc.queryForObject("SELECT COALESCE(SUM(version),0) FROM card", Integer.class));
    }
}
