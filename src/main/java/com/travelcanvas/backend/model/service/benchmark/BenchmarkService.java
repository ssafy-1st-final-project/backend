package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Catalog;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Item;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.ModelOption;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Request;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Scenario;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.benchmark.plan.SavedScheduleReview;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompts;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompts.Snapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import static com.travelcanvas.backend.model.service.benchmark.BenchmarkWorker.replace;

@Slf4j
@Service
@RequiredArgsConstructor
public class BenchmarkService {
    static final String SCENARIO_EVIDENCE_LIMIT = "SCENARIO_EVIDENCE_LIMIT";

    private final BenchmarkStore store;
    private final BenchmarkWorker worker;
    private final DevDataset dataset;
    private final AiCallRunner budget;
    private final Optional<ConstraintModel> live;
    private final ConstraintPrompts prompts;
    private final SavedScheduleReview review;

    /** 10.2 가정으로 화면과 CLI에서 같은 금액을 보여 준다. 실제 예약은 요청 크기로 다시 계산한다. */
    public Catalog catalog() {
        var versions = new TreeSet<Integer>(Comparator.reverseOrder());
        try {
            versions.addAll(prompts.versions());
        } catch (IllegalArgumentException unavailable) {
            // 목록 조회에 실패해도 확인 가능한 운영·후보 번호와 무료 점검은 유지한다.
        }
        var production = label("production");
        var candidate = label("candidate");
        if (production != null) {
            versions.add(production);
        }
        if (candidate != null) {
            versions.add(candidate);
        }
        return catalog(production, candidate, List.copyOf(versions));
    }

    private Integer label(String name) {
        try {
            return prompts.label(name).version();
        } catch (IllegalArgumentException unavailable) {
            return null;
        }
    }

    private Catalog catalog(Integer production, Integer candidate, List<Integer> versions) {
        var provider = budget.provider();
        var models = provider.models().stream().map(name -> ModelOption.builder().model(name)
                .estimatedCost(estimatePerExample(provider, name)).build()).toList();
        return Catalog.builder().promptName(prompts.builtin().name())
                .productionVersion(production).candidateVersion(candidate).promptVersions(versions)
                .provider(provider.name()).model(provider.getModel()).models(models)
                .unit(provider == AiProvider.GMS ? "CREDITS" : "USD")
                .estimates(Map.of("INTERPRET", models.getFirst().estimatedCost()))
                .liveEnabled(live.isPresent()).remaining(budget.remaining()).scenarios(dataset.scenarios().stream()
                        .map(s -> Scenario.builder().id(s.id()).title(s.title()).build()).toList()).build();
    }

    /** Sol은 프롬프트 v2로 dev20을 한 번 실행한 사용량을 견적에만 적용한다. */
    private static BigDecimal estimatePerExample(AiProvider provider, String model) {
        if (provider == AiProvider.GMS && "gpt-6.1-sol".equals(model)) {
            return provider.cost(model, 1_092, 388);
        }
        return provider.cost(model, 7_000, 2_000);
    }

    public static BigDecimal quote(Catalog catalog, String mode, List<String> ids, int repeats) {
        return quote(catalog, mode, ids, repeats, null);
    }

    /** 선택한 제공자의 모델별 단가로 계산한다. 무료 실행에는 모델을 지정할 수 없다. */
    public static BigDecimal quote(Catalog catalog, String mode, List<String> ids, int repeats, String model) {
        validate(ids, catalog.scenarios().stream().map(Scenario::id).toList());
        if (repeats < 1 || repeats > 10 || !Set.of("FIXED", "LIVE", "REPLAY").contains(mode)) {
            throw new IllegalArgumentException("응답 방식과 반복 횟수(1~10)를 확인하세요.");
        }
        if (!"LIVE".equals(mode)) {
            if (model != null) {
                throw new IllegalArgumentException("실모델 평가에만 모델을 지정하세요.");
            }
            return BigDecimal.ZERO;
        }
        var selected = Objects.requireNonNullElse(model, catalog.model());
        var option = catalog.models().stream().filter(item -> item.model().equals(selected)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("현재 제공자에서 지원하지 않는 모델입니다."));
        return option.estimatedCost().multiply(BigDecimal.valueOf((long) ids.size() * repeats));
    }

    private static void validate(List<String> values, List<String> allowed) {
        if (values == null || values.isEmpty() || values.size() > allowed.size()
                || values.stream().anyMatch(value -> value == null || !allowed.contains(value))
                || values.stream().distinct().count() != values.size()) {
            throw new IllegalArgumentException("DEV 시나리오를 중복 없이 선택하세요.");
        }
    }

    public List<Run> history() throws IOException {
        var runs = new ArrayList<Run>();
        for (var run : store.history()) {
            runs.add(review.supplement(recover(run)));
        }
        return List.copyOf(runs);
    }

    public Run get(UUID id) throws IOException {
        return review.supplement(original(id));
    }

    private Run original(UUID id) throws IOException {
        var run = store.read(id);
        if (run == null) {
            return Optional.ofNullable(store.archived(id)).orElseThrow();
        }
        return recover(run);
    }

    public String csv(UUID id) throws IOException {
        return store.csv(original(id));
    }

    /** 다른 모델이 실행 중이어도 소유자가 사라진 실행만 복구한다. */
    private Run recover(Run run) throws IOException {
        if (!"RUNNING".equals(run.status()) || run.settingsHash() == null) {
            return run;
        }
        try (var lease = store.acquireRecovery(run.runId())) {
            if (lease == null) {
                return run;
            }
            // 최초 조회와 잠금 사이에 정상 종료한 결과를 덮어쓰지 않는다.
            var latest = store.read(run.runId());
            if (!"RUNNING".equals(latest.status())) {
                return latest;
            }
            for (var item : latest.items()) {
                latest = replace(latest, worker.interrupted(item));
            }
            return finish(latest, "INTERRUPTED");
        }
    }

    /** 서로 다른 GMS 모델의 실평가만 병행한다. 같은 요청 ID는 종료 후에도 이전 결과를 돌려준다. */
    public Run start(Request request, UUID replay, boolean async) throws IOException {
        if (request.requestId() == null || request.mode() == null
                || !(replay == null ? Set.of("LIVE", "FIXED").contains(request.mode())
                        : "REPLAY".equals(request.mode()))) {
            throw new IllegalArgumentException("실행 ID와 응답 방식을 확인하세요.");
        }
        boolean paid = "LIVE".equals(request.mode());
        if (paid && request.model() == null) {
            request = request.toBuilder().model(budget.provider().getModel()).build();
        }
        var existing = store.read(request.requestId());
        if (existing != null) {
            checkDuplicate(existing, request, replay);
            return get(request.requestId());
        }
        if (paid != (request.promptVersion() != null) || paid && request.promptVersion() < 1) {
            throw new IllegalArgumentException("실모델 평가에만 버전 번호를 지정하세요.");
        }
        // 무료 점검과 재생에는 원격 프롬프트 조회가 필요 없다.
        var catalog = catalog(null, null, List.of());
        var price = quote(catalog, request.mode(), request.scenarioIds(), request.repeats(), request.model());
        if (!catalog.provider().equals(request.provider()) || request.estimatedCost() == null
                || price.compareTo(request.estimatedCost()) != 0) {
            throw new IllegalArgumentException("제공자와 예상 비용을 다시 확인하세요.");
        }
        var lease = store.acquire(request.requestId(), request.mode(), request.provider(), request.model());
        if (lease == null) {
            throw new IllegalStateException("이미 평가 중입니다.");
        }
        boolean handedOff = false;
        try {
            var duplicate = store.read(request.requestId());
            if (duplicate != null) {
                checkDuplicate(duplicate, request, replay);
                return duplicate;
            }
            if (worker.hasCharges(request.requestId())) {
                throw new IllegalStateException("기존 호출 장부에 있는 실행 ID입니다.");
            }
            store.checkNewRun(request.requestId(), replay, request.scenarioIds(), request.repeats());
            var run = prepare(request, replay, catalog, price);
            if (paid && (!catalog.liveEnabled() || price.compareTo(catalog.remaining()) > 0)) {
                return finish(run, catalog.liveEnabled() ? "BUDGET_BLOCKED" : "AI_DISABLED");
            }
            Snapshot prompt;
            try {
                prompt = paid ? prompts.evaluation(request.promptVersion()) : prompts.builtin();
            } catch (IllegalArgumentException unavailable) {
                return finish(run, "PROMPT_UNAVAILABLE");
            }
            if (paid) {
                String system = prompt.system().toLowerCase(Locale.ROOT);
                if (catalog.scenarios().stream().anyMatch(scenario -> system.contains(scenario.id()))) {
                    // 평가 자료 ID가 포함된 지시문은 예시별 정답이 유출될 수 있어 결제 전에 중단한다.
                    return finish(run, "PROMPT_CONTAINS_EXAMPLE");
                }
            }
            if (replay == null) {
                var items = run.items().stream()
                        .map(row -> row.toBuilder().promptHash(prompt.hash()).build()).toList();
                // 구형 슬롯 형식과 새 방문 시간대 형식을 쓴 실행은 프롬프트만 바꾼 비교에서 분리한다.
                run = run.toBuilder().items(items).promptName(prompt.name()).promptVersion(prompt.version())
                        .settingsHash(DevDataset.digest(run.settingsHash() + "\n" + run.model()
                                + "\n" + prompt.schema()))
                        .promptSource(paid ? prompt.source() : "FIXED").promptHash(prompt.hash()).build();
            }
            store.save(run);
            if (!async) {
                return execute(run, prompt);
            }
            var accepted = run;
            Thread.startVirtualThread(() -> {
                try (lease) {
                    execute(accepted, prompt);
                } catch (IOException | RuntimeException ex) {
                    log.error("평가 중단 {} {}", accepted.runId(), ex.getClass().getSimpleName());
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

    /** 동일 ID의 재전송에서 선택 조건이 바뀌면 과거 실행을 새 결과처럼 돌려주지 않는다. */
    private static void checkDuplicate(Run existing, Request request, UUID replay) {
        var scenarios = existing.items().stream().map(Item::scenarioId).distinct().toList();
        var model = "LIVE".equals(existing.mode()) ? existing.model() : null;
        if (existing.settingsHash() == null || !Objects.equals(existing.requestedVersion(), request.promptVersion())
                || !Objects.equals(model, request.model())
                || !Objects.equals(existing.replayOf(), replay) || !existing.mode().equals(request.mode())
                || !existing.provider().equals(request.provider()) || request.estimatedCost() == null
                || existing.estimatedCost().compareTo(request.estimatedCost()) != 0
                || !scenarios.equals(request.scenarioIds())
                || existing.items().size() != (long) scenarios.size() * request.repeats()) {
            throw new IllegalArgumentException("요청을 변경하면 새 실행 ID를 사용하세요.");
        }
    }

    /** 중단으로 실행되지 않은 항목까지 최초 요청 순서와 비교 기준을 보존한다. */
    private Run prepare(Request request, UUID replay, Catalog catalog, BigDecimal price) throws IOException {
        var version = BenchmarkVersion.current();
        var rows = new ArrayList<Item>();
        String model = "LIVE".equals(request.mode()) ? request.model() : request.mode();
        for (String id : request.scenarioIds()) {
            var input = dataset.inputHash(id);
            var answers = dataset.answerHash(id);
            var hash = dataset.hash(id);
            for (int repeat = 1; repeat <= request.repeats(); repeat++) {
                rows.add(Item.builder().scenarioId(id).method("A2").repeat(repeat).status("PENDING")
                        .inputHash(input).answerHash(answers).datasetHash(hash).model(model)
                        .cost(BigDecimal.ZERO).scores(Set.of()).metrics(Map.of()).build());
            }
        }
        return Run.builder().runId(request.requestId()).mode(request.mode()).provider(request.provider())
                .unit(catalog.unit()).createdAt(Instant.now()).status("RUNNING")
                .promptName(catalog.promptName()).promptSource(replay == null ? "UNAVAILABLE" : "REPLAY")
                .requestedVersion(request.promptVersion()).model(model)
                .estimatedCost(price).cost(BigDecimal.ZERO).items(rows).replayOf(replay)
                .gitCommit(version.gitCommit()).methodHash(version.methodHash()).settingsHash(version.settingsHash())
                .validatorHash(version.validatorHash()).solverHash(version.solverHash())
                .scorerHash(version.scorerHash()).standardsHash(version.standardsHash()).build();
    }

    /** 평가 결과를 먼저 보존한다. 점수 전송이 실패해도 다음 결과를 계속 계산한다. */
    private Run execute(Run run, Snapshot prompt) throws IOException {
        for (int index = 0; index < run.items().size(); index++) {
            var item = run.items().get(index);
            if (!"PENDING".equals(item.status())) {
                continue;
            }
            var result = worker.evaluate(run, item, prompt);
            run = replace(run, result);
            // 실패 회차와 같은 예시의 미실행 회차를 한 번에 기록해, 중간 복구 시에도 사유를 보존한다.
            if ("FAILED".equals(result.status()) && "EVIDENCE_LIMIT".equals(result.reason())) {
                run = stopPending(run, result.scenarioId(), SCENARIO_EVIDENCE_LIMIT);
            }
            store.save(run);
            run = replace(run, worker.publish(run, result));
            store.save(run);
            if ("UNCERTAIN".equals(result.status()) || "SCORING_FAILED".equals(result.reason())
                    || "BUDGET_BLOCKED".equals(result.reason())
                    || "MODEL_FAILED".equals(result.reason()) || "AI_DISABLED".equals(result.reason())) {
                return finish(run, result.reason());
            }
        }
        return finish(run, null);
    }

    /** 지정한 예시의 대기 회차만 건너뛴다. 예시를 지정하지 않으면 전체 실행을 중단한다. */
    private static Run stopPending(Run run, String scenarioId, String reason) {
        var rows = run.items().stream().map(item -> "PENDING".equals(item.status())
                && (scenarioId == null || scenarioId.equals(item.scenarioId()))
                ? item.toBuilder().status("STOPPED").reason(reason).build()
                : item).toList();
        return run.toBuilder().items(rows).build();
    }

    private Run finish(Run run, String reason) throws IOException {
        if (reason != null) {
            run = stopPending(run, null, reason);
        }
        boolean failed = run.items().stream().anyMatch(item -> !"COMPLETED".equals(item.status()));
        var done = run.toBuilder().reason(reason)
                .status(reason != null ? "STOPPED" : failed ? "FAILED" : "COMPLETED").build();
        store.save(done);
        return done;
    }

    /** 명시적 복구는 누락된 점수와 상세 링크만 처리한다. */
    public Run resend(UUID id) throws IOException {
        try (var lease = store.acquire()) {
            if (lease == null) {
                throw new IllegalStateException("평가 중에는 전송을 재개할 수 없습니다.");
            }
            var run = store.read(id);
            if (run == null || run.settingsHash() == null || "RUNNING".equals(run.status())) {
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
