package com.travelcanvas.backend.model.service.benchmark;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Item;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BenchmarkStatisticsTest {
    @Test
    void groupsAxisAndLocationByCardCountWithoutMistakingEmptyGroupsForZeroes() {
        var shortTrip = item("dev01", "G1", Map.of("region_total", 2.0, "region_known", 1.0,
                "region_correct", 1.0, "region_classified", 2.0, "region_wrong", 1.0,
                "region_unlocated_total", 1.0, "region_unlocated_classified", 1.0, "region_unlocated_wrong", 1.0));
        var longTrip = item("dev02", "G1", Map.of("region_total", 8.0, "region_known", 7.0,
                "region_correct", 5.0, "region_classified", 5.0, "region_unknown_correct", 1.0,
                "theme_total", 8.0, "theme_classified", 0.0));
        var stats = BenchmarkStatistics.compute(run(shortTrip, longTrip), "G1");

        assertThat(stats).containsEntry("region_accuracy", 6.0 / 8).containsEntry("region_coverage", 0.7)
                .containsEntry("region_wrong_rate", 0.1).containsEntry("region_unclassified_precision", 1.0 / 3)
                .containsEntry("region_unlocated_wrong_rate", 1.0).containsEntry("theme_coverage", 0.0)
                .doesNotContainKeys("region_located_accuracy", "theme_accuracy", "region_unlocated_accuracy",
                        "delta_region_accuracy", "unsupported_assignment_rate");
    }

    @Test
    void distinguishesConflictFailedAttemptsUnknownReservationsAndReusedInterpretations() {
        var solved = item("dev01", "A2", Map.of("feasible", 1.0, "reflected", 1.0, "expected_conditions", 2.0,
                "satisfied", 1.0, "conditions", 1.0, "matched_conditions", 1.0, "shared_interpretation", 1.0));
        var conflict = item("dev02", "A2", Map.of("feasible", 0.0, "expected_conditions", 4.0,
                "conditions", 3.0)).toBuilder().status("FAILED").reason("CONFLICT").build();
        var blocked = item("dev03", "A2", Map.of()).toBuilder().status("STOPPED").build();
        var timeout = item("dev04", "A2", Map.of()).toBuilder().status("UNCERTAIN").cost(BigDecimal.TEN).build();
        var stats = BenchmarkStatistics.compute(run(solved, conflict, blocked, timeout), "A2");

        assertThat(stats).containsEntry("completed", 1.0).containsEntry("failed", 1.0)
                .containsEntry("uncertain", 1.0).containsEntry("stopped", 1.0).containsEntry("cost", 10.0)
                .containsEntry("mean_cost", 0.0).containsEntry("feasible", 0.5)
                .containsEntry("preference_satisfaction", 0.5).containsEntry("condition_satisfaction", 1.0)
                .doesNotContainKeys("interpretation_f1", "p50_ms", "p95_ms");
    }

    @Test
    void usesSuccessfulStageTimesAndComputesInterpretationQualityFromExplicitCounts() {
        var first = item("dev01", "A4", Map.of("plan_ms", 10.0, "interpret_ms", 40.0,
                "matched_conditions", 1.0, "expected_conditions", 2.0, "conditions", 1.0,
                "proposed", 2.0, "rejected_evidence", 1.0));
        var second = item("dev02", "A4", Map.of("plan_ms", 20.0, "interpret_ms", 2.0,
                "matched_conditions", 2.0, "expected_conditions", 2.0, "conditions", 3.0,
                "proposed", 3.0, "rejected_evidence", 0.0));
        var stats = BenchmarkStatistics.compute(run(first, second), "A4");
        assertThat(stats).containsEntry("interpretation_f1", 0.75)
                .containsEntry("unsupported_evidence_rate", 0.2).containsEntry("p50_ms", 22.0)
                .containsEntry("p95_ms", 50.0).containsEntry("plan_p50_ms", 10.0)
                .containsEntry("plan_p95_ms", 20.0);
    }

    @Test
    void pairsByScenarioAndRepetitionBeforeBootstrappingAndExcludesUnmatchedSamples() {
        var base = item("dev01", "A1", Map.of("feasible", 0.0));
        var first = item("dev01", "A4", Map.of("feasible", 1.0));
        var next = item("dev02", "A1", Map.of("feasible", 1.0));
        var second = item("dev02", "A4", Map.of("feasible", 0.0));
        var unmatched = item("dev03", "A4", Map.of("feasible", 1.0));
        var run = run(base, first, first.toBuilder().repeat(2).build(), base.toBuilder().repeat(2).build(),
                next, second, unmatched);
        var stats = BenchmarkStatistics.compute(run, "A4");

        assertThat(stats).containsEntry("pairs_feasible", 2.0).containsEntry("delta_feasible", 0.0)
                .containsEntry("ci_low_feasible", -1.0).containsEntry("ci_high_feasible", 1.0)
                .doesNotContainKey("delta_preference_satisfaction")
                .isEqualTo(BenchmarkStatistics.compute(run, "A4"));
        assertThat(BenchmarkStatistics.compute(run(base, first), "A4")).containsEntry("delta_feasible", 1.0)
                .doesNotContainKeys("ci_low_feasible", "ci_high_feasible");
    }

    private static Item item(String id, String method, Map<String, Double> metrics) {
        return Item.builder().scenarioId(id).method(method).repeat(1).status("COMPLETED").cost(BigDecimal.ZERO)
                .metrics(metrics).latencyMs(500).build();
    }

    private static Run run(Item... items) {
        return Run.builder().items(List.of(items)).build();
    }
}
