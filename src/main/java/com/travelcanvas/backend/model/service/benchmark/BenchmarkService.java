package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Catalog;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Item;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Request;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Scenario;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanModels;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import static com.travelcanvas.backend.model.service.benchmark.BenchmarkWorker.replace;

@Slf4j
@Service
@RequiredArgsConstructor
public class BenchmarkService {
    private static final List<String> METHODS = List.of("G0", "G1", "A0", "A1", "A4", "A2");
    private final BenchmarkStore store;
    private final BenchmarkWorker worker;
    private final DevDataset dataset;
    private final AiCallRunner budget;
    private final Optional<PlanModels> live;

    /** 10.2 가정으로 화면과 CLI에서 같은 금액을 보여 준다. 실제 예약은 요청 크기로 다시 계산한다. */
    public Catalog catalog() {
        var provider = budget.provider();
        var estimates = Map.of("G0", BigDecimal.ZERO, "A0", BigDecimal.ZERO, "A2", BigDecimal.ZERO,
                "G1", provider.cost(3000, 1000), "A1", provider.cost(6000, 8000),
                "A4", provider.cost(7000, 8000), "INTERPRET", provider.cost(7000, 2000));
        return Catalog.builder().methods(METHODS).provider(provider.name()).model(provider.getModel())
                .unit(provider == AiProvider.GMS ? "CREDITS" : "USD").estimates(estimates)
                .liveEnabled(live.isPresent()).remaining(budget.remaining()).scenarios(dataset.scenarios().stream()
                        .map(s -> Scenario.builder().id(s.id()).title(s.title()).build()).toList()).build();
    }

    public static BigDecimal quote(Catalog catalog, String mode, List<String> ids, List<String> methods) {
        validate(ids, catalog.scenarios().stream().map(Scenario::id).toList());
        validate(methods, METHODS);
        if (!"LIVE".equals(mode)) {
            return BigDecimal.ZERO;
        }
        var prices = catalog.estimates();
        var price = methods.stream().map(prices::get).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (methods.contains("A4") || methods.contains("A2")) {
            price = price.add(prices.get("INTERPRET"));
        }
        return price.multiply(BigDecimal.valueOf(ids.size()));
    }

    private static void validate(List<String> values, List<String> allowed) {
        if (values == null || values.isEmpty() || values.size() > allowed.size()
                || values.stream().anyMatch(value -> value == null || !allowed.contains(value))
                || values.stream().distinct().count() != values.size()) {
            throw new IllegalArgumentException("DEV 시나리오와 방식을 중복 없이 선택하세요.");
        }
    }

    public List<Run> history() throws IOException {
        recover();
        return store.history();
    }

    public Run get(UUID id) throws IOException {
        var run = store.read(id);
        if (run == null) {
            throw new java.util.NoSuchElementException();
        }
        if ("RUNNING".equals(run.status())) {
            recover();
            return store.read(id);
        }
        return run;
    }

    /** 다른 실행자가 사라지고 파일 잠금이 풀린 경우에만 미완료 상태를 정리한다. */
    private void recover() throws IOException {
        try (var lease = store.acquire()) {
            if (lease != null) {
                for (var run : store.history()) {
                    if ("RUNNING".equals(run.status())) {
                        for (var item : run.items()) {
                            run = replace(run, worker.interrupted(item));
                        }
                        finish(run, "INTERRUPTED");
                    }
                }
            }
        }
    }

    /** 같은 요청 ID는 종료 후에도 이전 결과를 돌려준다. 다른 작업은 동시에 접수하지 않는다. */
    public synchronized Run start(Request request, UUID replay, boolean async) throws IOException {
        if (request.requestId() == null || request.mode() == null
                || !(replay == null ? Set.of("LIVE", "FIXED").contains(request.mode())
                        : "REPLAY".equals(request.mode()))) {
            throw new IllegalArgumentException("실행 ID와 응답 방식을 확인하세요.");
        }
        var existing = store.read(request.requestId());
        if (existing != null) {
            return get(request.requestId());
        }
        var catalog = catalog();
        var ids = request.scenarioIds();
        var methods = request.methods();
        var price = quote(catalog, request.mode(), ids, methods);
        if (replay != null && !List.of("G0", "A0", "A2").containsAll(methods)) {
            throw new IllegalArgumentException("무료 재생 대상이 아닙니다.");
        }
        if (!catalog.provider().equals(request.provider()) || request.estimatedCost() == null
                || price.compareTo(request.estimatedCost()) != 0) {
            throw new IllegalArgumentException("제공자와 예상 비용을 다시 확인하세요.");
        }
        var version = BenchmarkVersion.current();
        var rows = new ArrayList<Item>();
        for (String id : ids) {
            for (String method : METHODS) {
                if (methods.contains(method)) {
                    boolean free = "G0".equals(method) || "A0".equals(method);
                    rows.add(Item.builder().scenarioId(id).method(method).repeat(1).status("PENDING")
                            .cost(BigDecimal.ZERO).model(free ? "NONE" : request.mode())
                            .promptHash(free ? null : version.promptHash()).scores(Set.of()).metrics(Map.of()).build());
                }
            }
        }
        var run = Run.builder().runId(request.requestId()).mode(request.mode()).provider(request.provider())
                .unit(catalog.unit()).createdAt(Instant.now()).status("RUNNING").summary(Map.of())
                .estimatedCost(price).cost(BigDecimal.ZERO).items(rows).replayOf(replay)
                .gitCommit(version.gitCommit()).methodHash(version.methodHash())
                .standardsHash(version.standardsHash()).build();
        var lease = store.acquire();
        if (lease == null) {
            throw new IllegalStateException("이미 평가 중입니다.");
        }
        boolean handedOff = false;
        try {
            var duplicate = store.read(run.runId());
            if (duplicate != null) {
                return duplicate;
            }
            store.checkNewRun(run.runId(), replay, ids);
            store.save(run);
            if (price.signum() > 0 && (!catalog.liveEnabled() || price.compareTo(catalog.remaining()) > 0)) {
                return finish(run, catalog.liveEnabled() ? "BUDGET_BLOCKED" : "AI_DISABLED");
            }
            if (!async) {
                return execute(run);
            }
            Thread.startVirtualThread(() -> {
                try (lease) {
                    execute(run);
                } catch (IOException | RuntimeException ex) {
                    log.error("평가 중단 {} {}", run.runId(), ex.getClass().getSimpleName());
                }
            });
            handedOff = true;
            return run;
        } finally {
            if (!handedOff) {
                lease.close();
            }
        }
    }

    /** 평가 결과를 먼저 보존한다. 점수 전송이 실패해도 다음 결과를 계속 계산한다. */
    private Run execute(Run run) throws IOException {
        for (var item : run.items()) {
            var result = worker.evaluate(run, item);
            run = replace(run, result);
            store.save(run);
            run = replace(run, worker.publish(run, result));
            store.save(run);
            if ("UNCERTAIN".equals(result.status()) || "SCORING_FAILED".equals(result.reason())
                    || "BUDGET_BLOCKED".equals(result.reason()) || "EVIDENCE_LIMIT".equals(result.reason())
                    || "MODEL_FAILED".equals(result.reason()) || "AI_DISABLED".equals(result.reason())) {
                return finish(run, result.reason());
            }
        }
        return finish(run, null);
    }

    private Run finish(Run run, String reason) throws IOException {
        var rows = run.items().stream().map(item -> "PENDING".equals(item.status())
                ? item.toBuilder().status("STOPPED").reason(reason).build()
                : BenchmarkWorker.travelRatio(run, item)).toList();
        boolean failed = rows.stream().anyMatch(item -> !"COMPLETED".equals(item.status()));
        var done = run.toBuilder().items(rows).reason(reason)
                .status(reason != null ? "STOPPED" : failed ? "FAILED" : "COMPLETED").build();
        var stats = new HashMap<String, Map<String, Double>>();
        for (var method : rows.stream().map(Item::method).distinct().toList()) {
            stats.put(method, BenchmarkStatistics.compute(done, method));
        }
        var result = done.toBuilder().summary(stats).build();
        store.save(result);
        return result;
    }

    /** 명시적 복구는 누락된 점수와 상세 링크만 처리한다. */
    public Run resend(UUID id) throws IOException {
        try (var lease = store.acquire()) {
            if (lease == null) {
                throw new IllegalStateException("평가 중에는 전송을 재개할 수 없습니다.");
            }
            var run = store.read(id);
            if (run == null || "RUNNING".equals(run.status())) {
                throw new IllegalStateException("완료된 평가를 선택하세요.");
            }
            for (var row : run.items()) {
                boolean retry = !row.scores().isEmpty() && !"SENT".equals(row.scoreStatus());
                if (row.traceId() != null && (row.traceUrl() == null || retry)) {
                    run = replace(run, worker.publish(run, row));
                    store.save(run);
                }
            }
            return run;
        }
    }
}
