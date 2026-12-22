package com.travelcanvas.backend.model.service.benchmark;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.DoubleSummaryStatistics;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Item;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;

/** 실행별 관측치만 요약한다. 교차 검수 전 DEV 자료에 승자나 채택 여부를 부여하지 않는다. */
public final class BenchmarkStatistics {
    private static final int RESAMPLES = 2_000;
    private final List<Item> rows;
    private final Map<String, Double> values = new LinkedHashMap<>();

    private BenchmarkStatistics(Run run, String method) {
        rows = run.items().stream().filter(row -> row.method().equals(method)).toList();
    }

    /** 비용·실패는 결제된 행 기준, 품질 비율은 해당 지표가 실제 관측된 분자·분모의 합으로 계산한다. */
    public static Map<String, Double> compute(Run run, String method) {
        var summary = new BenchmarkStatistics(run, method);
        summary.execution();
        if (method.startsWith("G")) {
            summary.arrangement();
        } else {
            summary.planning();
        }
        switch (method) {
            case "G1" -> summary.compare(run, "G0", "region_accuracy", "region_coverage", "region_wrong_rate",
                    "theme_accuracy", "theme_coverage", "theme_wrong_rate");
            case "A4" -> summary.compare(run, "A1", "feasible", "preference_satisfaction");
            case "A2" -> summary.compare(run, "A4", "feasible", "condition_satisfaction");
            default -> { }
        }
        return Map.copyOf(summary.values);
    }

    private void execution() {
        values.put("completed", count("COMPLETED"));
        values.put("failed", count("FAILED"));
        values.put("stopped", count("STOPPED"));
        values.put("uncertain", count("UNCERTAIN"));
        var sum = rows.stream().map(Item::cost).reduce(BigDecimal.ZERO, BigDecimal::add);
        values.put("cost", sum.doubleValue());

        // 사용량을 모르는 시도는 예약액 합계에는 남기지만 성공분 단가·지연 표본에서는 제외한다.
        var completed = rows.stream().filter(row -> "COMPLETED".equals(row.status())).toList();
        completed.stream().mapToDouble(row -> row.cost().doubleValue()).average()
                .ifPresent(mean -> values.put("mean_cost", mean));
        percentiles("", completed.stream().mapToDouble(this::duration).sorted().toArray());
        var plan = completed.stream().filter(row -> row.metrics().containsKey("plan_ms"))
                .mapToDouble(row -> row.metrics().get("plan_ms")).sorted().toArray();
        percentiles("plan_", plan);
    }

    private double duration(Item item) {
        var m = item.metrics();
        if (m.containsKey("plan_ms")) {
            return m.get("plan_ms") + m.getOrDefault("interpret_ms", 0.0);
        }
        return m.getOrDefault("joint_ms", m.getOrDefault("arrange_ms", (double) item.latencyMs()));
    }

    private double count(String status) {
        return rows.stream().filter(row -> status.equals(row.status())).count();
    }

    /** 단일 표본은 CSV 원시값만 남긴다. 경험 분포의 누적 비율이 목표 이상인 첫 관측치를 택한다. */
    private void percentiles(String prefix, double[] sorted) {
        if (sorted.length >= 2) {
            values.put(prefix + "p50_ms", sorted[(sorted.length - 1) / 2]);
            values.put(prefix + "p95_ms", sorted[(int) Math.ceil(sorted.length * 0.95) - 1]);
        }
    }

    private void arrangement() {
        for (var axis : List.of("region_", "theme_")) {
            for (var group : List.of("", "located_", "unlocated_")) {
                String key = axis + group;
                double total = sum(rows, key + "total");
                double assigned = sum(rows, key + "classified");
                ratio(key + "accuracy", sum(rows, key + "correct"), sum(rows, key + "known"));
                ratio(key + "coverage", assigned, total);
                ratio(key + "wrong_rate", sum(rows, key + "wrong"), total);
                ratio(key + "unclassified_precision", sum(rows, key + "unknown_correct"), total - assigned);
                ratio(key + "unsupported_evidence_rate",
                        sum(rows, key + "rejected_evidence"), sum(rows, key + "proposed"));
            }
        }
        ratio("unsupported_assignment_rate", sum(rows, "rejected_evidence"), sum(rows, "proposed"));
    }

    private void planning() {
        // 계획 충돌은 feasible=0으로 세고 계획이 필요한 나머지 지표의 분모에서는 뺀다.
        mean("feasible");
        mean("travel_ratio");
        var planned = rows.stream().filter(row -> row.metrics().containsKey("reflected")).toList();
        ratio("preference_satisfaction", sum(planned, "reflected"), sum(planned, "expected_conditions"));
        ratio("must_visit_rate", sum(planned, "must_included"), sum(planned, "must_possible"));
        ratio("exclusion_accuracy", sum(planned, "correct_reasons"), sum(planned, "excluded"));
        var staged = rows.stream().filter(row -> row.metrics().containsKey("satisfied")).toList();
        ratio("condition_satisfaction", sum(staged, "satisfied"), sum(staged, "conditions"));

        // A4·A2가 공유한 해석은 원래 호출이 있는 방식에서만 한 번 집계한다.
        var interpreted = rows.stream().filter(row -> row.metrics().containsKey("matched_conditions")
                && !row.metrics().containsKey("shared_interpretation")).toList();
        ratio("interpretation_f1", 2 * sum(interpreted, "matched_conditions"),
                sum(interpreted, "conditions") + sum(interpreted, "expected_conditions"));
        ratio("unsupported_evidence_rate", sum(interpreted, "rejected_evidence"), sum(interpreted, "proposed"));
    }

    private void mean(String name) {
        rows.stream().filter(row -> row.metrics().containsKey(name)).mapToDouble(row -> row.metrics().get(name))
                .average().ifPresent(mean -> values.put(name, mean));
    }

    private double sum(List<Item> items, String name) {
        return items.stream().mapToDouble(row -> row.metrics().getOrDefault(name, 0.0)).sum();
    }

    private void ratio(String name, double numerator, double denominator) {
        if (denominator > 0) {
            values.put(name, numerator / denominator);
        }
    }

    private record Pair(String scenario, int repeat) {
        Pair(Item row) {
            this(row.scenarioId(), row.repeat());
        }
    }

    /** 같은 반복끼리 차를 구하고, 반복 수가 많은 시나리오도 표본 한 개로 취급한다. */
    private void compare(Run run, String baseline, String... keys) {
        var controls = run.items().stream().filter(row -> baseline.equals(row.method()))
                .collect(Collectors.toMap(Pair::new, Function.identity()));
        for (String key : keys) {
            var pairs = new TreeMap<String, DoubleSummaryStatistics>();
            for (var row : rows) {
                var other = controls.get(new Pair(row));
                if (other != null && row.metrics().containsKey(key) && other.metrics().containsKey(key)) {
                    pairs.computeIfAbsent(row.scenarioId(), ignored -> new DoubleSummaryStatistics())
                            .accept(row.metrics().get(key) - other.metrics().get(key));
                }
            }
            if (!pairs.isEmpty()) {
                var deltas = pairs.values().stream().mapToDouble(DoubleSummaryStatistics::getAverage).toArray();
                values.put("pairs_" + key, (double) deltas.length);
                values.put("delta_" + key, Arrays.stream(deltas).average().orElseThrow());
                if (deltas.length > 1) {
                    bootstrap(key, deltas);
                }
            }
        }
    }

    /** 고정 시드의 짝지은 복원 추출로 95% 구간을 재현한다. 0을 포함하면 차이를 확인할 수 없다. */
    private void bootstrap(String key, double[] deltas) {
        var random = new Random(42L);
        var sampled = new double[RESAMPLES];
        for (int i = 0; i < sampled.length; i++) {
            double sum = 0;
            for (int j = 0; j < deltas.length; j++) {
                sum += deltas[random.nextInt(deltas.length)];
            }
            sampled[i] = sum / deltas.length;
        }
        Arrays.sort(sampled);
        values.put("ci_low_" + key, sampled[RESAMPLES / 40 - 1]);
        values.put("ci_high_" + key, sampled[RESAMPLES - RESAMPLES / 40 - 1]);
    }
}
