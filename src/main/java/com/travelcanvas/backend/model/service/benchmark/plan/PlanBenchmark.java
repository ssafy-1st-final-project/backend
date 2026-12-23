package com.travelcanvas.backend.model.service.benchmark.plan;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.travelcanvas.backend.exception.PlanConflictException;
import com.travelcanvas.backend.model.service.benchmark.BenchmarkResult;
import com.travelcanvas.backend.model.service.benchmark.DevAnswers;
import com.travelcanvas.backend.model.service.benchmark.DevScenario;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanAssessment.Output;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompts.Snapshot;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.planner.ItineraryPlanner;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Trace;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class PlanBenchmark {
    private final PlanGateway gateway;
    private final ItineraryPlanner solver;
    private final ConstraintValidator validator;
    private final PlanAssessment assessment;
    private final JsonMapper json;

    /** 한 실행의 고정된 버전으로 매번 새로 해석한다. 정답은 계산이 끝난 뒤에만 연다. */
    public BenchmarkResult run(DevScenario scenario, Supplier<DevAnswers> truth, String mode, String model,
                               String saved, Consumer<String> save, Trace trace, Snapshot prompt) {
        if (!Set.of("FIXED", "LIVE", "REPLAY").contains(mode) || "REPLAY".equals(mode) != (saved != null)) {
            throw new IllegalArgumentException("저장된 해석은 재생 모드에서만 사용합니다.");
        }
        var metrics = new LinkedHashMap<String, Double>();
        trace.count("candidate_count", scenario.trip().candidates().size());
        var output = calculate(scenario, mode, model, saved, save, trace, prompt, metrics);
        if (output.failure() != null) {
            trace.outcome(output.failure());
            trace.fail();
        }
        try (var step = trace.step("score")) {
            try {
                return assessment.evaluate(scenario, truth.get(), output, metrics, step, "REPLAY".equals(mode));
            } catch (RuntimeException ex) {
                step.fail();
                throw ex;
            }
        }
    }

    private Output calculate(DevScenario scenario, String mode, String model, String saved, Consumer<String> save,
                             Trace trace, Snapshot prompt, Map<String, Double> metrics) {
        PlanConditions conditions;
        if ("REPLAY".equals(mode)) {
            try (var step = trace.step("reuse-interpretation")) {
                conditions = gateway.restore(scenario, saved);
                step.count("condition_count", conditions.conditions().size());
            }
        } else {
            long start = System.nanoTime();
            var call = gateway.interpret(scenario, mode, model, trace, prompt);
            metrics.put("interpret_ms", elapsed(start));
            if (call.reason() != null) {
                return new Output(null, null, null, call.reason());
            }
            conditions = call.value();
            // 솔버나 채점에 실패해도 이미 결제하고 검증한 해석은 남긴다.
            save.accept(gateway.archive(conditions));
        }
        if ("LIVE".equals(mode) && conditions.exceedsEvidenceLimit()) {
            return new Output(conditions, null, null, "EVIDENCE_LIMIT");
        }
        var input = PlanConditions.planningInput(scenario, conditions.conditions(), json, validator);
        metrics.put("delivered", (double) input.rules().size());
        try (var step = trace.step("solver")) {
            long start = System.nanoTime();
            try {
                return new Output(conditions, input, solver.plan(input), null);
            } catch (PlanConflictException ex) {
                step.outcome("CONFLICT");
                metrics.put("conflict_count", (double) ex.constraintIds().size());
                return new Output(conditions, input, null, "CONFLICT");
            } finally {
                metrics.put("plan_ms", elapsed(start));
            }
        }
    }

    private double elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
