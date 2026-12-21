package com.travelcanvas.backend.model.service.benchmark.plan;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.benchmark.BenchmarkResult;
import com.travelcanvas.backend.model.service.benchmark.DevAnswers;
import com.travelcanvas.backend.model.service.benchmark.DevScenario;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanConditions.Rule;
import com.travelcanvas.backend.model.service.constraint.Condition;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.eval.ConditionSatisfaction;
import com.travelcanvas.backend.model.service.eval.PlanScorer;
import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Step;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
class PlanAssessment {
    private final PlanScorer scorer;
    private final ConstraintValidator validator;
    private final JsonMapper json;

    record Output(PlanConditions interpretation, PlanningInput input, Itinerary plan, String failure) {
    }

    /** 기획 9.3에 따라 해석 품질, 받은 조건의 준수 여부, 정답 선호 반영 여부를 별도로 센다. */
    BenchmarkResult evaluate(String method, DevScenario scenario, DevAnswers answers, Output output,
                             Map<String, Double> metrics, Step step) {
        var scores = new HashSet<String>();
        var expected = answers.constraints().valueStream().map(row -> json.treeToValue(row, Condition.class))
                .filter(item -> !"UNSUPPORTED".equals(item.type())).map(Rule::from).distinct().toList();
        var truth = PlanConditions.planningInput(scenario, expected, json, validator);
        if (output.interpretation() != null) {
            interpretation(metrics, expected, output.interpretation());
            if (!metrics.containsKey("shared_interpretation")) {
                scores.add("interpretation_f1");
                scores.add("unsupported_evidence_rate");
            }
        }
        String scheduleHash = null;
        if (output.plan() != null) {
            var plan = output.plan();
            var evaluation = scorer.evaluate(output.input(), plan);
            step.count("violation_count", evaluation.findings().size());
            metrics.put("feasible", evaluation.feasible() ? 1.0 : 0.0);
            metrics.put("violation_count", (double) evaluation.findings().size());
            for (var finding : evaluation.findings()) {
                metrics.merge("violation_" + finding.violation().name().toLowerCase(Locale.ROOT),
                        1.0, Double::sum);
            }
            metrics.put("visited", (double) evaluation.visited());
            metrics.put("excluded", (double) evaluation.excluded());
            metrics.put("travel_minutes", (double) evaluation.travelMinutes());
            metrics.put("correct_reasons", (double) evaluation.correctReasons());
            ratio(metrics, "exclusion_accuracy", evaluation.correctReasons(), evaluation.excluded());
            preferences(metrics, truth, expected, answers.exclusions(), plan);
            scores.add("preference_satisfaction");
            if ("A4".equals(method) || "A2".equals(method)) {
                int satisfied = ConditionSatisfaction.count(output.input(), plan);
                metrics.put("satisfied", (double) satisfied);
                ratio(metrics, "condition_satisfaction", satisfied, output.input().rules().size());
                scores.add("condition_satisfaction");
            }
            scheduleHash = PlanPrompts.digest(json.writeValueAsString(List.of(plan.days(), plan.exclusions())));
        } else if ("CONFLICT".equals(output.failure())) {
            // 충돌은 시도한 계획에 포함한다. 일정이 필요한 다른 지표는 측정하지 않는다.
            metrics.put("feasible", 0.0);
        }
        scores.add("feasible");
        scores.retainAll(metrics.keySet());
        return new BenchmarkResult(metrics, scores, output.failure(), scheduleHash);
    }

    private void interpretation(Map<String, Double> metrics, List<Rule> expected, PlanConditions result) {
        var labels = Set.copyOf(expected);
        long matches = result.conditions().stream().filter(labels::contains).count();
        int predicted = result.conditions().size();
        metrics.put("proposed", (double) result.proposed());
        metrics.put("rejected_evidence", (double) result.rejectedEvidence());
        metrics.put("conditions", (double) predicted);
        metrics.put("matched_conditions", (double) matches);
        metrics.put("expected_conditions", (double) labels.size());
        ratio(metrics, "unsupported_evidence_rate", result.rejectedEvidence(), result.proposed());
        ratio(metrics, "interpretation_precision", matches, predicted);
        ratio(metrics, "interpretation_recall", matches, labels.size());
        ratio(metrics, "interpretation_f1", 2 * matches, predicted + labels.size());
    }

    private void preferences(Map<String, Double> metrics, PlanningInput truth, List<Rule> expected,
                             Map<Long, String> impossible, Itinerary plan) {
        int reflected = ConditionSatisfaction.count(truth, plan);
        metrics.put("expected_conditions", (double) expected.size());
        metrics.put("reflected", (double) reflected);
        ratio(metrics, "preference_satisfaction", reflected, expected.size());

        // 고정 정답에서 방문 자체가 불가능한 카드만 필수 후보 분모에서 뺀다.
        var eligible = expected.stream().filter(rule -> "MUST_VISIT".equals(rule.type())).map(Rule::cardId)
                .filter(id -> !impossible.containsKey(id) || "USER_AVOID".equals(impossible.get(id)))
                .collect(Collectors.toSet());
        long included = plan.days().stream().flatMap(day -> day.stops().stream())
                .map(Itinerary.Stop::cardId).distinct().filter(eligible::contains).count();
        metrics.put("must_possible", (double) eligible.size());
        metrics.put("must_included", (double) included);
        ratio(metrics, "must_visit_rate", included, eligible.size());
    }

    private void ratio(Map<String, Double> metrics, String name, long count, long total) {
        if (total > 0) {
            metrics.put(name, (double) count / total);
        }
    }
}
