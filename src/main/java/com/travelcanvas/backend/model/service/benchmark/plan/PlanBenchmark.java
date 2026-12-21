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
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.planner.A0Planner;
import com.travelcanvas.backend.model.service.planner.ItineraryPlanner;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Trace;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class PlanBenchmark {
    private final PlanGateway gateway;
    private final A0Planner baseline;
    private final ItineraryPlanner solver;
    private final ConstraintValidator validator;
    private final PlanAssessment assessment;
    private final JsonMapper json;

    /** 각 방식의 결과가 나온 뒤에만 정답을 열고 채점한다. 실행 중인 보드와는 연결하지 않는다. */
    public BenchmarkResult run(String method, DevScenario scenario, Supplier<DevAnswers> truth, String mode,
                               String sharedJson, Consumer<String> saveShared, Trace trace) {
        if (!Set.of("FIXED", "LIVE", "REPLAY").contains(mode) || "REPLAY".equals(mode)
                && !("A0".equals(method) || "A2".equals(method) && sharedJson != null)) {
            throw new IllegalArgumentException("재생은 A0 또는 저장된 해석이 있는 A2만 가능합니다.");
        }
        var metrics = new LinkedHashMap<String, Double>();
        trace.count("candidate_count", scenario.trip().candidates().size());
        var output = switch (method) {
            case "A0" -> solve(null, PlanningInput.baseline(scenario.trip()), metrics, trace);
            case "A1" -> joint(scenario, mode, metrics, trace);
            case "A4", "A2" -> staged(method, scenario, mode, sharedJson, saveShared, metrics, trace);
            default -> throw new IllegalArgumentException("지원하지 않는 일정 방식입니다.");
        };
        if (output.failure() != null) {
            trace.outcome(output.failure());
            trace.fail();
        }
        try (var step = trace.step("score")) {
            try {
                return assessment.evaluate(method, scenario, truth.get(), output, metrics, step);
            } catch (RuntimeException ex) {
                step.fail();
                throw ex;
            }
        }
    }

    private Output joint(DevScenario scenario, String mode, Map<String, Double> metrics, Trace trace) {
        long start = System.nanoTime();
        var call = gateway.joint(scenario, mode, trace);
        metrics.put("joint_ms", elapsed(start));
        if (call.reason() != null) {
            return new Output(null, null, null, call.reason());
        }
        var result = call.value();
        return new Output(result.conditions(), input(scenario, result.conditions()), result.itinerary(), null);
    }

    private Output staged(String method, DevScenario scenario, String mode, String sharedJson,
                          Consumer<String> saveShared, Map<String, Double> metrics, Trace trace) {
        PlanConditions conditions;
        if (sharedJson == null) {
            long start = System.nanoTime();
            var call = gateway.interpret(scenario, mode, trace);
            metrics.put("interpret_ms", elapsed(start));
            if (call.reason() != null) {
                return new Output(null, null, null, call.reason());
            }
            // 계획 호출 직전에 중단되더라도 이미 결제한 해석을 잃지 않는다.
            sharedJson = gateway.archive(call.value());
            saveShared.accept(sharedJson);
            conditions = gateway.restore(scenario, sharedJson);
        } else {
            try (var step = trace.step("reuse-interpretation")) {
                conditions = gateway.restore(scenario, sharedJson);
                step.count("condition_count", conditions.conditions().size());
                metrics.put("shared_interpretation", 1.0);
            }
        }
        var input = input(scenario, conditions);
        if ("A2".equals(method)) {
            return solve(conditions, input, metrics, trace);
        }
        if ("LIVE".equals(mode) && conditions.exceedsEvidenceLimit()) {
            return new Output(conditions, input, null, "EVIDENCE_LIMIT");
        }
        long start = System.nanoTime();
        var call = gateway.plan(scenario, mode, conditions, trace);
        metrics.put("plan_ms", elapsed(start));
        return new Output(conditions, input, call.value(), call.reason());
    }

    private PlanningInput input(DevScenario scenario, PlanConditions conditions) {
        return PlanConditions.planningInput(scenario, conditions.conditions(), json, validator);
    }

    private Output solve(PlanConditions conditions, PlanningInput input, Map<String, Double> metrics, Trace trace) {
        try (var step = trace.step("solver")) {
            long start = System.nanoTime();
            try {
                var itinerary = conditions == null ? baseline.plan(input.trip()) : solver.plan(input);
                return new Output(conditions, input, itinerary, null);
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
