package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dao.BenchmarkCallMapper;
import com.travelcanvas.backend.model.dao.BenchmarkCallMapper.Usage;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Item;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;
import com.travelcanvas.backend.model.service.benchmark.arrange.ArrangementBenchmark;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanBenchmark;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Source;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
@RequiredArgsConstructor
class BenchmarkWorker {
    private final DevDataset dataset;
    private final BenchmarkStore store;
    private final ArrangementBenchmark arrangement;
    private final PlanBenchmark planner;
    private final BenchmarkCallMapper ledger;
    private final AiTracing tracing;
    private final BenchmarkScores scores;
    private final JsonMapper json;

    /** 호출 직전 ID부터 기록해 프로세스가 종료되어도 예약과 결과를 다시 연결한다. */
    Item evaluate(Run run, Item pending) throws IOException {
        try (var trace = tracing.start("benchmark-" + run.mode(), Source.TEAM_SYNTHETIC,
                pending.method(), run.runId().toString())) {
            var active = pending.toBuilder().status("RUNNING").traceId(trace.traceId()).build();
            store.save(replace(run, active));
            var scenario = dataset.scenario(active.scenarioId());
            String method = active.method();
            var source = run.replayOf() == null ? run.runId() : run.replayOf();
            String shared = "A2".equals(method) ? store.interpretation(source, active) : null;
            BenchmarkResult result;
            long start = System.nanoTime();
            try {
                if (method.startsWith("G")) {
                    result = arrangement.evaluate(scenario, method, "LIVE".equals(run.mode()), trace);
                } else if ("A2".equals(method) && shared == null && (run.replayOf() != null
                        || run.items().stream().anyMatch(row -> "A4".equals(row.method())))) {
                    // 선행 해석이 실패했을 때 A2가 같은 호출을 다시 결제하지 않게 한다.
                    result = new BenchmarkResult(Map.of(), Set.of(), "MISSING_INTERPRETATION");
                } else {
                    result = planner.run(method, scenario, () -> dataset.answers(scenario.id()), run.mode(), shared,
                            value -> store.saveInterpretation(run.runId(), active, value), trace);
                }
            } catch (RuntimeException ex) {
                trace.fail();
                log.warn("평가 실패 {} {} {} {}", run.runId(), scenario.id(), method, ex.getClass().getSimpleName());
                result = new BenchmarkResult(Map.of(), Set.of(), "SCORING_FAILED");
            }
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            var calls = ledger.forTrace(trace.traceId());
            String reason = result.failure();
            if ("LIVE".equals(run.mode()) && exceedsLimit(result.metrics())) {
                reason = "EVIDENCE_LIMIT";
            }
            String status = reason == null ? "COMPLETED" : "FAILED";
            if (calls.stream().anyMatch(call -> call.inputTokens() <= 0 || call.outputTokens() <= 0)) {
                status = "UNCERTAIN";
                if (reason == null) {
                    reason = "UNKNOWN_USAGE";
                }
            }
            var item = usage(active, calls).status(status).reason(reason).latencyMs(elapsed)
                    .datasetHash(dataset.hash(scenario.id())).metrics(result.metrics()).scores(result.scores())
                    .scoreStatus("PENDING").scheduleHash(result.scheduleHash());
            if (shared != null && !"SCORING_FAILED".equals(reason)) {
                var node = json.readTree(shared);
                item.interpretationTraceId(node.path("traceId").asString())
                        .promptHash(node.path("promptHash").asString())
                        .model(node.path("model").asString());
            }
            return item.build();
        }
    }

    private boolean exceedsLimit(Map<String, Double> values) {
        return values.getOrDefault("unsupported_evidence_rate", 0.0) > 0.05
                || values.getOrDefault("unsupported_assignment_rate", 0.0) > 0.05;
    }

    Item publish(Run run, Item item) {
        // 프로젝트 조회와 점수 전송은 각각 실패할 수 있다. 복구 시 성공한 단계는 반복하지 않는다.
        var link = item.traceUrl() == null ? scores.link(item.traceId()) : item.traceUrl();
        var status = "SENT".equals(item.scoreStatus()) ? item.scoreStatus() : scores.publish(run.runId(), item);
        return item.toBuilder().traceUrl(link).scoreStatus(status).build();
    }

    /** 진행 중에 프로세스가 사라졌다면 장부만 복원한다. 모델은 재호출하지 않는다. */
    Item interrupted(Item item) {
        if (!"RUNNING".equals(item.status())) {
            return item;
        }
        var calls = ledger.forTrace(item.traceId());
        return usage(item, calls).status(calls.isEmpty() ? "STOPPED" : "UNCERTAIN").reason("INTERRUPTED").build();
    }

    private Item.ItemBuilder usage(Item item, List<Usage> calls) {
        var builder = item.toBuilder();
        if (calls.isEmpty()) {
            return builder;
        }
        return builder.cost(calls.stream().map(Usage::cost).reduce(BigDecimal.ZERO, BigDecimal::add))
                .model(calls.getFirst().model())
                .promptHash(calls.stream().map(Usage::promptHash).distinct().collect(Collectors.joining("|")))
                .inputTokens(calls.stream().mapToInt(Usage::inputTokens).sum())
                .outputTokens(calls.stream().mapToInt(Usage::outputTokens).sum())
                .phases(calls.stream().map(c -> String.join(":", c.purpose(), Integer.toString(c.inputTokens()),
                        Integer.toString(c.outputTokens()), c.cost().toPlainString(), Long.toString(c.latencyMs()),
                        c.status(), c.promptHash())).collect(Collectors.joining("|")));
    }

    static Run replace(Run run, Item updated) {
        var rows = run.items().stream().map(i -> i.scenarioId().equals(updated.scenarioId())
                && i.method().equals(updated.method()) && i.repeat() == updated.repeat() ? updated : i).toList();
        return run.toBuilder().items(rows).cost(rows.stream().map(Item::cost)
                .reduce(BigDecimal.ZERO, BigDecimal::add)).build();
    }

    /** 같은 시나리오의 실행 가능한 결과만 이동시간 비교 기준으로 삼는다. */
    static Item travelRatio(Run run, Item row) {
        if (!row.metrics().containsKey("travel_minutes") || row.metrics().getOrDefault("feasible", 0.0) != 1) {
            return row;
        }
        var min = run.items().stream().filter(i -> i.scenarioId().equals(row.scenarioId())
                && i.repeat() == row.repeat() && i.metrics().getOrDefault("feasible", 0.0) == 1
                && i.metrics().containsKey("travel_minutes"))
                .mapToDouble(i -> i.metrics().get("travel_minutes")).min();
        if (min.isEmpty() || min.getAsDouble() == 0) {
            return row;
        }
        var metrics = new HashMap<>(row.metrics());
        metrics.put("travel_ratio", metrics.get("travel_minutes") / min.getAsDouble());
        return row.toBuilder().metrics(metrics).build();
    }
}
