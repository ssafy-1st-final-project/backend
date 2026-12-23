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
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompts;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanBenchmark;
import com.travelcanvas.backend.model.service.benchmark.plan.SavedScheduleReview;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles({"local", "test-db"})
class BenchmarkServiceTest {
    @Autowired private JsonMapper json;
    @Autowired private DevDataset dataset;
    @Autowired private ConstraintPrompts prompts;
    @Autowired private PlanBenchmark plan;
    @Autowired private SavedScheduleReview review;
    @Autowired private AiCallRunner budget;
    @Autowired private AiTracing tracing;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BenchmarkCallMapper ledger;

    private BenchmarkService service(Path temp) {
        return service(temp, new BenchmarkScores(null, ""));
    }

    private BenchmarkService service(Path temp, BenchmarkScores scores) {
        var store = new BenchmarkStore(temp.toString(), json);
        var worker = new BenchmarkWorker(dataset, store, plan, ledger, tracing, scores, json);
        return new BenchmarkService(store, worker, dataset, budget, Optional.empty(), prompts, review);
    }

    private Request request(String mode, List<String> ids, int repeats, BigDecimal cost) {
        return Request.builder().requestId(UUID.randomUUID()).mode(mode).provider(budget.provider().name())
                .scenarioIds(ids).repeats(repeats).promptVersion("LIVE".equals(mode) ? 1 : null).estimatedCost(cost).build();
    }

    @Test
    void runsEachRepeatAndReopensWithoutBillingOrChangingBoards(@TempDir Path temp) throws Exception {
        var runner = service(temp);
        var before = state();
        var ids = List.of("dev01", "dev02", "dev03");
        var fixed = request("FIXED", ids, 2, BigDecimal.ZERO);
        var result = runner.start(fixed, null, false);
        assertThat(result.items()).hasSize(6).allSatisfy(item -> {
            assertThat(item.status()).as(item.scenarioId() + item.method() + item.reason()).isEqualTo("COMPLETED");
            assertThat(item.cost()).isEqualByComparingTo("0");
            assertThat(item.traceId()).hasSize(32);
            assertThat(item.scores()).isNotEmpty();
        });
        assertThat(result.items()).extracting("traceId").doesNotHaveDuplicates();
        var first = result.items().getFirst();
        assertThat(first.scenarioId()).isEqualTo("dev01");
        assertThat(first.detail().expected()).hasSize(3);
        assertThat(first.detail().extracted()).hasSize(4);
        assertThat(first.metrics()).containsEntry("matched_conditions", 3.0).containsEntry("extra", 1.0);
        assertThat(result.promptSource()).isEqualTo("FIXED");
        var reopened = service(temp);
        var duplicate = reopened.start(fixed, null, true);
        assertThat(duplicate.items()).isEqualTo(result.items());
        assertThat(reopened.history()).hasSize(1);
        assertThat(BenchmarkCsv.render(duplicate))
                .isEqualTo(Files.readString(temp.resolve("results/" + result.runId() + ".csv")));
        var replay = request("REPLAY", ids, 2, BigDecimal.ZERO);
        var again = reopened.start(replay, result.runId(), false);
        assertThat(again.status()).isEqualTo("COMPLETED");
        for (var row : again.items()) {
            var original = result.items().stream().filter(it -> it.scenarioId().equals(row.scenarioId())
                    && it.repeat() == row.repeat()).findFirst().orElseThrow();
            assertThat(row.scheduleHash()).isEqualTo(original.scheduleHash());
            assertThat(row.interpretationTraceId()).isNotBlank().isEqualTo(original.interpretationTraceId());
        }
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void scoresEveryDevFixtureWithoutExternalCalls(@TempDir Path temp) throws Exception {
        var runner = service(temp);
        var ids = dataset.scenarios().stream().map(DevScenario::id).toList();
        var req = request("FIXED", ids, 1, BigDecimal.ZERO);
        var before = state();
        var result = runner.start(req, null, false);
        assertThat(result.items()).hasSize(20).allSatisfy(row -> {
            assertThat(row.status()).as(row.scenarioId() + row.method()).isIn("COMPLETED", "FAILED");
            if ("FAILED".equals(row.status())) {
                assertThat(row.reason()).as(row.scenarioId() + row.method()).isEqualTo("CONFLICT");
            }
        });
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void rejectsForeignInputAndQuotesEveryRepeat(@TempDir Path temp) throws Exception {
        var runner = service(temp);
        var catalog = runner.catalog();
        var ids = List.of("dev01");
        var price = BenchmarkService.quote(catalog, "LIVE", ids, 2);
        assertThat(price).isEqualByComparingTo(catalog.estimates().get("INTERPRET").multiply(BigDecimal.TWO));
        var live = request("LIVE", ids, 2, price);
        var stopped = runner.start(live, null, false);
        assertThat(stopped.reason()).isEqualTo("AI_DISABLED");
        assertThat(stopped.items()).allMatch(row -> "STOPPED".equals(row.status()));
        for (var invalid : List.of("dev21", "../dev01", "board")) {
            var req = request("FIXED", List.of(invalid), 1, BigDecimal.ZERO);
            assertThatThrownBy(() -> runner.start(req, null, false)).isInstanceOf(IllegalArgumentException.class);
        }
        for (int invalid : List.of(0, 11)) {
            var req = request("FIXED", ids, invalid, BigDecimal.ZERO);
            assertThatThrownBy(() -> runner.start(req, null, false)).isInstanceOf(IllegalArgumentException.class);
        }
        var wrong = request("LIVE", ids, 1, BigDecimal.ZERO);
        assertThatThrownBy(() -> runner.start(wrong, null, false)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void downloadsLatestCheckpointIfTheCsvWriteWasInterrupted(@TempDir Path temp) throws Exception {
        var fixed = request("FIXED", List.of("dev01"), 1, BigDecimal.ZERO);
        var run = service(temp).start(fixed, null, false);
        var path = temp.resolve("results/" + run.runId() + ".csv");
        var expected = Files.readString(path);
        Files.writeString(path, "stale");
        assertThat(service(temp).csv(run.runId())).isEqualTo(expected);
        assertThat(Files.readString(path)).isEqualTo("stale");
    }

    @Test
    void checksReplaySourceAndPreservesExistingCsvEvenWithoutCheckpoints(@TempDir Path temp) throws Exception {
        var runner = service(temp);
        var fixed = request("FIXED", List.of("dev01"), 1, BigDecimal.ZERO);
        var id = runner.start(fixed, null, false).runId();
        var csv = temp.resolve("results/" + id + ".csv");
        var saved = Files.readString(csv);
        Files.delete(temp.resolve(".runs/" + id + ".json"));

        var replay = request("REPLAY", List.of("dev01"), 1, BigDecimal.ZERO);
        var other = request("REPLAY", List.of("dev02"), 1, BigDecimal.ZERO);
        assertThatThrownBy(() -> runner.start(fixed, null, false)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> runner.start(replay, UUID.randomUUID(), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> runner.start(other, id, false)).isInstanceOf(IllegalArgumentException.class);
        var missingRepeat = request("REPLAY", List.of("dev01"), 2, BigDecimal.ZERO);
        assertThatThrownBy(() -> runner.start(missingRepeat, id, false)).isInstanceOf(IllegalArgumentException.class);
        assertThat(runner.start(replay, id, false).status()).isEqualTo("COMPLETED");
        assertThat(Files.readString(csv)).isEqualTo(saved);
    }

    @Test
    void neverRetriesAnInterruptedItemOrOverwritesAnActiveJob(@TempDir Path temp) throws Exception {
        var store = new BenchmarkStore(temp.toString(), json);
        var runner = service(temp);
        var req = request("FIXED", List.of("dev01"), 2, BigDecimal.ZERO);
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

    @Test
    void sharesModelAndRequestLocksAcrossStoresAndRecoversOnlyAbandonedRuns(@TempDir Path temp) throws Exception {
        var web = new BenchmarkStore(temp.toString(), json);
        var cli = new BenchmarkStore(temp.toString(), json);
        var runner = service(temp);
        var done = runner.start(request("FIXED", List.of("dev01"), 1, BigDecimal.ZERO), null, false);
        var abandoned = done.toBuilder().mode("LIVE").provider("GMS").model("gpt-6.1-sol").status("RUNNING").build();
        web.save(abandoned);
        var active = abandoned.toBuilder().runId(UUID.randomUUID()).model("gpt-6-luna").build();
        try (var luna = web.acquire(active.runId(), "LIVE", "GMS", active.model())) {
            assertThat(luna).isNotNull();
            assertThat(cli.acquire(active.runId(), "LIVE", "GMS", abandoned.model())).isNull();
            assertThat(cli.acquire(UUID.randomUUID(), "LIVE", "GMS", active.model())).isNull();
            assertThat(cli.acquire(UUID.randomUUID(), "LIVE", "OPENAI", "gpt-6.2-sol")).isNull();
            assertThat(cli.acquire(UUID.randomUUID(), "FIXED", "GMS", null)).isNull();
            assertThat(cli.acquire(UUID.randomUUID(), "REPLAY", "GMS", null)).isNull();
            web.save(active);
            assertThat(runner.get(abandoned.runId()).reason()).isEqualTo("INTERRUPTED");
            assertThat(runner.get(active.runId()).status()).isEqualTo("RUNNING");
            try (var sol = cli.acquire(UUID.randomUUID(), "LIVE", "GMS", abandoned.model())) {
                assertThat(sol).isNotNull();
            }
            assertThat(cli.acquire()).isNull();
        }
        assertThat(runner.get(active.runId()).reason()).isEqualTo("INTERRUPTED");
        try (var exclusive = cli.acquire()) {
            assertThat(exclusive).isNotNull();
            assertThat(web.acquire(UUID.randomUUID(), "LIVE", "GMS", "gpt-6.1-sol")).isNull();
        }
    }

    @Test
    void retainsCsvAndResendsOnlyMissingScores(@TempDir Path temp) throws Exception {
        var sender = mock(BenchmarkScores.class);
        when(sender.publish(any(), any())).thenReturn("FAILED", "SENT");
        var runner = service(temp, sender);
        var before = state();
        var request = request("FIXED", List.of("dev01"), 1, BigDecimal.ZERO);
        var result = runner.start(request, null, false);
        var row = result.items().getFirst();
        assertThat(row.scoreStatus()).isEqualTo("FAILED");
        assertThat(result.status()).isEqualTo("COMPLETED");
        var id = result.runId();
        var reopened = service(temp, sender);
        assertThat(BenchmarkCsv.render(reopened.get(id)))
                .isEqualTo(Files.readString(temp.resolve("results/" + id + ".csv")))
                .contains(row.traceId(), "FAILED");
        var retry = reopened.resend(id).items().getFirst();
        assertThat(retry.traceId()).isEqualTo(row.traceId());
        assertThat(retry.scoreStatus()).isEqualTo("SENT");
        reopened.resend(id);
        verify(sender, times(2)).publish(any(), any());
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void restoresMissingTraceLinkWithoutResendingAcknowledgedScores(@TempDir Path temp) throws Exception {
        var sender = mock(BenchmarkScores.class);
        when(sender.link(any())).thenReturn(null, "https://example.org/trace");
        when(sender.publish(any(), any())).thenReturn("SENT");
        var runner = service(temp, sender);
        var req = request("FIXED", List.of("dev01"), 1, BigDecimal.ZERO);
        var result = runner.start(req, null, false);

        assertThat(result.items().getFirst().traceUrl()).isNull();
        var recovered = runner.resend(result.runId()).items().getFirst();
        assertThat(recovered.traceUrl()).isEqualTo("https://example.org/trace");
        assertThat(recovered.scoreStatus()).isEqualTo("SENT");
        runner.resend(result.runId());
        verify(sender).publish(any(), any());
        verify(sender, times(2)).link(any());
    }

    @Test
    void recoversAPendingReservationWithoutRepeatingTheRequest(@TempDir Path temp) throws Exception {
        var store = new BenchmarkStore(temp.toString(), json);
        var runner = service(temp);
        var req = request("FIXED", List.of("dev01"), 1, BigDecimal.ZERO);
        var done = runner.start(req, null, false);
        // 지원이 끝난 모델도 기존 요청의 비용과 상태만 복구하고 새 호출은 하지 않는다.
        var live = req.toBuilder().mode("LIVE").promptVersion(1).provider("GMS").model("gpt-4o-mini")
                .estimatedCost(new BigDecimal("22.5")).build();
        var row = done.items().getFirst().toBuilder().status("RUNNING").model(live.model()).build();
        var active = done.toBuilder().status("RUNNING").mode(live.mode()).provider(live.provider()).model(live.model())
                .requestedVersion(live.promptVersion()).estimatedCost(live.estimatedCost()).items(List.of(row)).build();
        store.save(active);
        jdbc.update("""
                INSERT INTO ai_call_log (purpose, provider, model, prompt_file, prompt_hash, input_tokens,
                                         output_tokens, est_cost_usd, est_cost_credits, latency_ms, status,
                                         trace_id, eval_run_id)
                VALUES ('INTERPRET', 'GMS', ?, 'demo', 'demo', 0, 0, 0, 33.12, 0, 'PENDING', ?, ?)
                """, live.model(), row.traceId(), done.runId().toString());
        try {
            var seen = state();
            var recovered = runner.get(done.runId());
            assertThat(recovered.items().getFirst().status()).isEqualTo("UNCERTAIN");
            assertThat(recovered.items().getFirst().model()).isEqualTo(live.model());
            assertThat(recovered.cost()).isEqualByComparingTo("33.12");
            assertThat(runner.start(live, null, false)).isEqualTo(recovered);
            assertThatThrownBy(() -> runner.start(req, null, false)).isInstanceOf(IllegalArgumentException.class);
            assertThat(state()).isEqualTo(seen);
        } finally {
            jdbc.update("DELETE FROM ai_call_log WHERE trace_id = ?", row.traceId());
        }
    }

    private List<Integer> state() {
        return List.of(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log", Integer.class),
                jdbc.queryForObject("SELECT COUNT(*) FROM itinerary", Integer.class),
                jdbc.queryForObject("SELECT COALESCE(SUM(version),0) FROM card", Integer.class));
    }
}
