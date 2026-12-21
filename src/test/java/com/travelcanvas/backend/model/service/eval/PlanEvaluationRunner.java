package com.travelcanvas.backend.model.service.eval;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.travelcanvas.backend.config.EvaluationTracing;
import com.travelcanvas.backend.exception.PlanConflictException;
import com.travelcanvas.backend.model.service.constraint.FixedInterpretation;
import com.travelcanvas.backend.model.service.eval.EvaluationFiles.Key;
import com.travelcanvas.backend.model.service.eval.EvaluationFiles.Sample;
import com.travelcanvas.backend.model.service.eval.PlanEvaluation.Method;
import com.travelcanvas.backend.model.service.eval.PlanEvaluation.Options;
import com.travelcanvas.backend.model.service.eval.PlanEvaluationCsv.Result;
import com.travelcanvas.backend.model.service.eval.PlanEvaluationCsv.Row;
import com.travelcanvas.backend.model.service.planner.A0Planner;
import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.ItineraryPlanner;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@RequiredArgsConstructor
final class PlanEvaluationRunner {
    private final EvaluationTracing tracing;
    private final JsonMapper json = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private final ItineraryPlanner planner = new ItineraryPlanner();
    private final A0Planner baseline = new A0Planner(planner);
    private final PlanScorer scorer = new PlanScorer();

    Path run(Path root, Options options, EvaluationVersion version) throws IOException {
        String dataset = Files.readString(root.resolve("datasets").resolve(options.dataset() + ".json"));
        String hash = EvaluationVersion.hash(dataset);
        var scenarios = PlanScenario.read(json, dataset, options.scenarios());
        Map<Key, FixedInterpretation> replay = options.replay() == null ? Map.of()
                : EvaluationFiles.read(json, root, options.replay(), hash);
        if (options.replay() != null) {
            for (var scenario : scenarios) {
                for (int index = 0; index < options.repeat(); index++) {
                    var key = new Key(scenario.id(), index + 1);
                    if (!replay.containsKey(key)) {
                        throw new IllegalArgumentException("해당 시나리오와 반복 번호의 해석이 없습니다. " + key);
                    }
                }
            }
        }
        var rows = new ArrayList<Row>();
        var samples = new ArrayList<Sample>();
        Path result;
        try (var files = new EvaluationFiles(root, options.runId())) {
            for (var scenario : scenarios) {
                for (int index = 0; index < options.repeat(); index++) {
                    var key = new Key(scenario.id(), index + 1);
                    for (var method : options.methods()) {
                        var row = evaluate(options, scenario, key, method, replay.get(key));
                        rows.add(row);
                        if (row.interpretation() != null) {
                            samples.add(new Sample(key, row.interpretation()));
                        }
                    }
                }
            }
            String archive = files.archive(json, hash, samples);
            String archiveHash = archive == null ? "" : EvaluationVersion.hash(archive);
            String csv = new PlanEvaluationCsv(options, version, hash, archiveHash).render(rows);
            result = files.publish(archive, csv);
        }
        rows.forEach(row -> row.sendScores(tracing));
        return result;
    }

    private Row evaluate(Options options, PlanScenario scenario, Key key, Method method, FixedInterpretation saved)
            throws IOException {
        try (var trace = tracing.tracing().start("plan-eval-fixed", AiTracing.Source.TEAM_SYNTHETIC,
                method.name(), options.runId())) {
            trace.count("repetition", key.repetition());
            try {
                FixedInterpretation interpretation = null;
                long interpretMs = 0;
                PlanningInput input;
                if (method == Method.A0) {
                    input = PlanningInput.baseline(scenario.trip());
                } else {
                    if (saved == null) {
                        long start = System.nanoTime();
                        interpretation = scenario.interpret(json, trace);
                        interpretMs = elapsed(start);
                    } else {
                        interpretation = saved;
                    }
                    input = scenario.planningInput(json, interpretation);
                }
                var result = plan(method, input, trace);
                boolean interpretedHere = interpretation != null && saved == null;
                return new Row(key, method, trace.traceId(), interpretation, interpretedHere, interpretMs, result);
            } catch (RuntimeException | IOException ex) {
                trace.fail();
                throw ex;
            }
        }
    }

    /** 계획 시간에서 해석과 독립 채점을 제외한다. 충돌은 시도로 기록하고 다음 방식으로 넘어간다. */
    private Result plan(Method method, PlanningInput input, AiTracing.Trace trace) {
        Itinerary plan;
        long planMs;
        try (var step = trace.step("plan")) {
            long start = System.nanoTime();
            try {
                plan = switch (method) {
                    case A0 -> baseline.plan(input.trip());
                    case A2 -> planner.plan(input);
                };
                planMs = elapsed(start);
            } catch (PlanConflictException ex) {
                step.outcome("CONFLICT");
                return new Result(elapsed(start), null, "", ex.constraintIds(), 0);
            }
        }
        try (var step = trace.step("score")) {
            var evaluation = scorer.evaluate(input, plan);
            step.count("violation_count", evaluation.findings().size());
            String schedule = json.writeValueAsString(List.of(plan.days(), plan.exclusions()));
            return new Result(planMs, evaluation, EvaluationVersion.hash(schedule), List.of(),
                    ConditionSatisfaction.count(input, plan));
        }
    }

    private long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
