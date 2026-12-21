package com.travelcanvas.backend.model.service.arrange;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.ai.AiModel.Answer;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.benchmark.BenchmarkResult;
import com.travelcanvas.backend.model.service.benchmark.DevDataset;
import com.travelcanvas.backend.model.service.benchmark.arrange.ArrangementBenchmark;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ArrangementBenchmarkTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final DevDataset dataset = new DevDataset(json);
    private final ArrangementModel model = mock(ArrangementModel.class);
    private final AiCallMapper ledger = mock(AiCallMapper.class);
    private ArrangementBenchmark benchmark;

    @BeforeEach
    void initialize() throws Exception {
        var calls = new AiCallRunner(ledger, AiProvider.GMS, BigDecimal.valueOf(1000));
        var rules = new JejuRules(json);
        var classifier = new ArrangementClassifier(rules, Optional.of(model), new ArrangementPrompt(), calls, json);
        benchmark = new ArrangementBenchmark(rules, classifier, dataset);
    }

    private BenchmarkResult evaluate(String id, String method, boolean live) {
        try (var tracing = AiTracing.local();
             var trace = tracing.start("benchmark", AiTracing.Source.TEAM_SYNTHETIC, method, "test")) {
            return benchmark.evaluate(dataset.scenario(id), method, live, trace);
        }
    }

    @Test
    void scoresLocatedAndUnlocatedCardsSeparatelyWithoutBilling() {
        var baseline = evaluate("dev01", "G0", true);
        assertThat(baseline.metrics()).containsEntry("region_correct", 4.0)
                .containsEntry("region_known", 10.0).containsEntry("region_coverage", 4.0 / 12)
                .containsEntry("region_wrong_rate", 0.0).containsEntry("region_unclassified_precision", 2.0 / 8)
                .containsEntry("region_located_accuracy", 1.0).containsEntry("region_unlocated_accuracy", 0.0)
                .doesNotContainKeys("region_located_unclassified_precision", "unsupported_assignment_rate");
        assertThat(baseline.scores()).hasSize(18).contains("theme_wrong_rate", "region_coverage")
                .doesNotContain("region_unclassified_precision", "theme_known");
        var fixed = evaluate("dev02", "G1", false);
        // 고정 응답이 서귀포 맛집에 남부를 배정한다. 정답이 미분류여도 잘못 묶은 한 건이다.
        assertThat(fixed.metrics()).containsEntry("region_wrong_rate", 1.0 / 12)
                .containsEntry("region_unlocated_wrong_rate", 1.0 / 8)
                .containsEntry("unsupported_assignment_rate", 0.0)
                .doesNotContainKey("region_located_unsupported_evidence_rate");
        verifyNoInteractions(ledger, model);
    }

    @Test
    void allDevScenariosHaveIndependentFixedAndRuleScores() {
        for (var scenario : dataset.scenarios()) {
            var id = scenario.id();
            var baseline = evaluate(id, "G0", false);
            var enhanced = evaluate(id, "G1", false);
            assertThat(enhanced.failure()).isNull();
            assertThat(enhanced.metrics()).containsEntry("region_located_correct",
                    baseline.metrics().get("region_located_correct")).containsEntry("rejected_evidence", 0.0);
            assertThat(enhanced.scores()).isSubsetOf(enhanced.metrics().keySet());
        }
        verifyNoInteractions(ledger, model);
    }

    @Test
    void usesRealBatchingAndDistinguishesRejectedQuotesFromMissingReferences() {
        prepareCalls();
        when(model.call(anyString(), anyString())).thenAnswer(invocation -> {
            var first = json.readTree((String) invocation.getArgument(1)).get(0);
            var forged = Map.of("cardId", first.required("cardId").asLong(), "axis", "REGION",
                    "key", "남부", "sourceSpan", "다른 카드에서 가져온 인용");
            var missing = Map.of("cardId", 999, "axis", "REGION", "key", "동부", "sourceSpan", "성산");
            return new Answer(json.writeValueAsString(Map.of("assignments", List.of(forged, missing))), 90, 20);
        });
        var result = evaluate("dev03", "G1", true);
        assertThat(result.metrics()).containsEntry("proposed", 4.0).containsEntry("rejected_evidence", 2.0)
                .containsEntry("unsupported_assignment_rate", 0.5)
                .containsEntry("region_unlocated_unsupported_evidence_rate", 1.0);
        verify(ledger, times(2)).reserve(any());
        verify(model, times(2)).call(anyString(), anyString());
    }

    @Test
    void doesNotScoreRuleFallbackAsModelSuccess() {
        prepareCalls();
        when(model.call(anyString(), anyString())).thenThrow(new IllegalStateException());
        var result = evaluate("dev01", "G1", true);
        assertThat(result.failure()).isEqualTo("MODEL_FAILED");
        assertThat(result.metrics()).containsOnlyKeys("arrange_ms");
        assertThat(result.scores()).isEmpty();
    }

    private void prepareCalls() {
        when(model.name()).thenReturn("test");
        when(ledger.totalCost("GMS")).thenReturn(BigDecimal.ZERO);
        doAnswer(invocation -> {
            invocation.<AiCallMapper.Call>getArgument(0).setId(1L);
            return null;
        }).when(ledger).reserve(any());
    }
}
