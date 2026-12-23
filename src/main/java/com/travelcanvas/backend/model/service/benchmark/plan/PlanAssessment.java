package com.travelcanvas.backend.model.service.benchmark.plan;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.travelcanvas.backend.model.dto.benchmark.Benchmark;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Card;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Detail;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Visit;
import com.travelcanvas.backend.model.service.benchmark.BenchmarkResult;
import com.travelcanvas.backend.model.service.benchmark.DevAnswers;
import com.travelcanvas.backend.model.service.benchmark.DevDataset;
import com.travelcanvas.backend.model.service.benchmark.DevScenario;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanConditions.Rule;
import com.travelcanvas.backend.model.service.constraint.Condition;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.eval.AchievableConditions;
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
    BenchmarkResult evaluate(DevScenario scenario, DevAnswers answers, Output output,
                             Map<String, Double> metrics, Step step, boolean replay) {
        var scores = new HashSet<String>();
        var expected = expectedRules(answers, json);
        var truth = PlanConditions.planningInput(scenario, expected, json, validator);
        var detail = detail(scenario, expected, truth, output);
        if (output.interpretation() != null) {
            var result = output.interpretation();
            metrics.put("proposed", (double) result.proposed());
            metrics.put("rejected_evidence", (double) result.rejectedEvidence());
            ratio(metrics, "unsupported_evidence_rate", result.rejectedEvidence(), result.proposed());
            interpretation(metrics, expected, result.conditions());
            if (!replay) {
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
            scheduleMetrics(metrics, detail, truth, plan);
            requiredVisits(metrics, detail.expected(), answers.exclusions(), plan);
            scores.add("preference_satisfaction");
            scores.add("condition_satisfaction");
            scheduleHash = scheduleHash(json, plan);
        } else if ("CONFLICT".equals(output.failure())) {
            // 충돌은 시도한 계획에 포함한다. 일정이 필요한 다른 지표는 측정하지 않는다.
            metrics.put("feasible", 0.0);
        }
        scores.add("feasible");
        scores.retainAll(metrics.keySet());
        return new BenchmarkResult(metrics, scores, output.failure(), scheduleHash, detail);
    }

    static List<Rule> expectedRules(DevAnswers answers, JsonMapper json) {
        return answers.constraints().valueStream().map(row -> json.treeToValue(row, Condition.class))
                .filter(item -> !"UNSUPPORTED".equals(item.type())).map(Rule::from).distinct().toList();
    }

    /** 실행 당시의 합성 카드와 해석·일정 사본을 보관해 나중에 예시가 바뀌어도 대조할 수 있다. */
    private Detail detail(DevScenario scenario, List<Rule> expected, PlanningInput truth, Output output) {
        var cards = scenario.candidates().stream().map(card -> Card.builder().cardId(card.cardId())
                .nameDesc(card.nameDesc()).placeName(card.placeName()).build()).toList();
        var plan = output.plan();
        List<Visit> visits = plan == null ? List.of() : plan.days().stream().flatMap(day -> day.stops().stream()
                .map(stop -> Visit.builder().date(day.date()).cardId(stop.cardId())
                        .arriveAt(stop.arriveAt()).departAt(stop.departAt()).build())).toList();
        var extracted = output.interpretation() == null ? List.<Rule>of() : output.interpretation().conditions();
        return Detail.builder().cards(cards).visits(visits).expected(rules(expected, truth, plan))
                .exclusions(plan == null ? null : exclusions(output.input(), plan))
                .extracted(rules(extracted, output.input(), plan)).build();
    }

    static String scheduleHash(JsonMapper json, Itinerary plan) {
        return DevDataset.digest(json.writeValueAsString(List.of(plan.days(), plan.exclusions())));
    }

    /** 모델의 실제 해석으로 결정된 제외 사유를 저장한다. 정답의 예상 제외 목록은 사용하지 않는다. */
    static List<Benchmark.Exclusion> exclusions(PlanningInput input, Itinerary plan) {
        return plan.exclusions().stream().map(item -> Benchmark.Exclusion.builder()
                .cardId(item.cardId()).reasonCode(item.reasonCode().name())
                .reasonText(ExclusionExplanation.explain(input, item)).build()).toList();
    }

    /** 원래 반영률과 구분해 함께 지킬 수 있는 정답 수를 기록한다. */
    static void scheduleMetrics(Map<String, Double> metrics, Detail detail, PlanningInput truth, Itinerary plan) {
        long satisfied = detail.extracted().stream().filter(Benchmark.Rule::satisfied).count();
        metrics.put("satisfied", (double) satisfied);
        metrics.put("delivered", (double) detail.extracted().size());
        ratio(metrics, "condition_satisfaction", satisfied, detail.extracted().size());
        long reflected = detail.expected().stream().filter(Benchmark.Rule::satisfied).count();
        metrics.put("reflected", (double) reflected);
        ratio(metrics, "preference_satisfaction", reflected, detail.expected().size());
        AchievableConditions.measure(truth, plan).ifPresent(result -> {
            metrics.put("achievable_conditions", (double) result.possible());
            metrics.put("achievable_reflected", (double) result.reflected());
            ratio(metrics, "achievable_satisfaction", result.reflected(), result.possible());
        });
    }

    static List<Benchmark.Rule> rules(List<Rule> rules, PlanningInput input, Itinerary plan) {
        var satisfied = plan == null ? null : ConditionSatisfaction.matches(input, plan);
        return IntStream.range(0, rules.size()).mapToObj(i -> {
            var rule = rules.get(i);
            return Benchmark.Rule.builder().type(rule.type()).cardId(rule.cardId()).params(rule.params())
                    .satisfied(satisfied == null ? null : satisfied.get(i)).build();
        }).toList();
    }

    static void interpretation(Map<String, Double> metrics, List<Rule> expected, List<Rule> extracted) {
        var labels = Set.copyOf(expected);
        long matches = extracted.stream().filter(labels::contains).count();
        int predicted = extracted.size();
        metrics.put("conditions", (double) predicted);
        metrics.put("matched_conditions", (double) matches);
        metrics.put("expected_conditions", (double) labels.size());
        metrics.put("missing", (double) (labels.size() - matches));
        metrics.put("extra", (double) (predicted - matches));
        ratio(metrics, "interpretation_precision", matches, predicted);
        ratio(metrics, "interpretation_recall", matches, labels.size());
        ratio(metrics, "interpretation_f1", 2 * matches, predicted + labels.size());
    }

    private void requiredVisits(Map<String, Double> metrics, List<Benchmark.Rule> expected,
                                Map<Long, String> impossible, Itinerary plan) {
        // 고정 정답에서 방문 자체가 불가능한 카드만 필수 후보 분모에서 뺀다.
        var eligible = expected.stream().filter(rule -> "MUST_VISIT".equals(rule.type())).map(Benchmark.Rule::cardId)
                .filter(id -> !impossible.containsKey(id) || "USER_AVOID".equals(impossible.get(id)))
                .collect(Collectors.toSet());
        long included = plan.days().stream().flatMap(day -> day.stops().stream())
                .map(Itinerary.Stop::cardId).distinct().filter(eligible::contains).count();
        metrics.put("must_possible", (double) eligible.size());
        metrics.put("must_included", (double) included);
        ratio(metrics, "must_visit_rate", included, eligible.size());
    }

    private static void ratio(Map<String, Double> metrics, String name, long count, long total) {
        if (total > 0) {
            metrics.put(name, (double) count / total);
        }
    }
}
