package com.travelcanvas.backend.model.service.benchmark.plan;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.ai.AiModel;
import com.travelcanvas.backend.model.service.ai.AiModel.Answer;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.benchmark.BenchmarkResult;
import com.travelcanvas.backend.model.service.benchmark.DevAnswers;
import com.travelcanvas.backend.model.service.benchmark.DevScenario;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.eval.PlanScorer;
import com.travelcanvas.backend.model.service.planner.A0Planner;
import com.travelcanvas.backend.model.service.planner.ItineraryPlanner;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PlanBenchmarkTest {
    private static final String CONDITIONS = """
            {"constraints":[
              {"cardId":1,"type":"MUST_VISIT","params":{},"sourceSpan":"꼭"},
              {"cardId":1,"type":"DURATION","params":{"minutes":90},"sourceSpan":"90분"}
            ]}
            """;
    private static final String PLAN = """
            {"days":[
              {"date":"2027-04-05","stops":[
                {"cardId":1,"arriveAt":"09:15","departAt":"10:45","travelMin":15}
              ],"returnTravelMin":8},
              {"date":"2027-04-06","stops":[],"returnTravelMin":0}
            ],"exclusions":[{"cardId":2,"reasonCode":"NO_LOCATION"}]}
            """;

    private final JsonMapper json = JsonMapper.builder().build();
    private final AiCallMapper ledger = mock(AiCallMapper.class);
    private final ConstraintModel interpreter = mock(ConstraintModel.class);
    private final AiModel oneShot = mock(AiModel.class);
    private final AiModel staged = mock(AiModel.class);
    private final AtomicReference<String> shared = new AtomicReference<>();
    private PlanBenchmark benchmark;
    private DevScenario scenario;
    private DevAnswers answers;

    @BeforeEach
    void setup() throws IOException {
        when(ledger.totalCost("GMS")).thenReturn(BigDecimal.ZERO);
        doAnswer(invocation -> {
            invocation.<AiCallMapper.Call>getArgument(0).setId(20L);
            return null;
        }).when(ledger).reserve(any());
        var calls = new AiCallRunner(ledger, AiProvider.GMS, BigDecimal.valueOf(1000));
        var validator = new ConstraintValidator(json);
        var solver = new ItineraryPlanner();
        var gateway = new PlanGateway(PlanPrompts.load(new ConstraintPrompt()), Optional.of(interpreter),
                Optional.of(new PlanModels(oneShot, staged)), calls, validator);
        benchmark = new PlanBenchmark(gateway, new A0Planner(solver), solver, validator,
                new PlanAssessment(new PlanScorer(), validator, json), json);
        var start = LocalDate.of(2027, 4, 5);
        var hours = new Trip.Window(LocalTime.of(9, 0), LocalTime.of(18, 0));
        var trip = new Trip(start, 2, hours, 3L, List.of(
                new Trip.Candidate(1L, "관광지", 10L, Map.of(start, List.of(hours), start.plusDays(1), List.of())),
                new Trip.Candidate(2L, "기타", null, Map.of())),
                Map.of(3L, Map.of(10L, 15), 10L, Map.of(3L, 8)));
        scenario = new DevScenario("dev01", "합성", 2, trip,
                Map.of(start, Weather.CLEAR, start.plusDays(1), Weather.RAIN),
                Map.of(1L, new DevScenario.Text("꼭 90분 머물기", "장소"), 2L, new DevScenario.Text(null, null)),
                json.readTree(CONDITIONS), json.readTree(PLAN), List.of(), null);
        answers = new DevAnswers("DRAFT", scenario.fixedResponse().get("constraints"),
                Map.of(2L, "NO_LOCATION"), Map.of());
    }

    private BenchmarkResult run(String method, String mode) {
        try (var tracing = AiTracing.local();
             var trace = tracing.start("plan-eval", AiTracing.Source.TEAM_SYNTHETIC, method, "test-run")) {
            return benchmark.run(method, scenario, () -> answers, mode, shared.get(), shared::set, trace);
        }
    }

    @Test
    void fixedOutputsAndFreeReplayUseNoLedgerAndMeasureOnlyApplicableMetrics() {
        var baseline = run("A0", "FIXED");
        assertThat(baseline.metrics()).containsEntry("preference_satisfaction", 0.5)
                .containsEntry("feasible", 1.0).containsEntry("must_visit_rate", 1.0)
                .doesNotContainKeys("condition_satisfaction", "interpretation_f1");
        assertThat(run("A0", "REPLAY").scheduleHash()).isEqualTo(baseline.scheduleHash());
        var joint = run("A1", "FIXED");
        assertThat(joint.scores()).containsExactlyInAnyOrder("feasible", "preference_satisfaction",
                "interpretation_f1", "unsupported_evidence_rate");
        assertThat(shared.get()).isNull();
        var plan = run("A4", "FIXED");
        assertThat(plan.metrics()).containsEntry("condition_satisfaction", 1.0)
                .containsEntry("exclusion_accuracy", 1.0).containsEntry("travel_minutes", 23.0)
                .containsEntry("interpretation_f1", 1.0);
        assertThat(plan.scheduleHash()).isEqualTo(joint.scheduleHash());
        assertThat(shared.get()).contains("DURATION", "90").doesNotContain("sourceSpan", "머물기", "nameDesc");
        var solved = run("A2", "FIXED");
        assertThat(solved.metrics()).containsEntry("shared_interpretation", 1.0)
                .containsEntry("preference_satisfaction", 1.0);
        assertThat(solved.scores()).containsExactlyInAnyOrder("feasible", "preference_satisfaction",
                "condition_satisfaction");
        assertThat(run("A2", "REPLAY").scheduleHash()).isEqualTo(solved.scheduleHash());
        assertThat(solved.scheduleHash()).isNotEqualTo(baseline.scheduleHash());
        verifyNoInteractions(ledger, interpreter, staged, oneShot);
    }

    @Test
    void stopsBeforePayingForThePlanWhenInterpretationUsageIsMissing() {
        when(interpreter.name()).thenReturn("gpt-4o-mini");
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(CONDITIONS, 8, 0));

        var result = run("A4", "LIVE");

        assertThat(result.failure()).isEqualTo("UNKNOWN_USAGE");
        assertThat(result.metrics()).doesNotContainKey("plan_ms");
        assertThat(shared.get()).isNull();
        verify(ledger).reserve(any());
        verifyNoInteractions(staged, oneShot);
    }

    @Test
    void liveMockSharesOneInterpretationAndNeverRepairsTheLlmSchedule() {
        String invalid = PLAN.replace("09:15", "09:10");
        when(interpreter.name()).thenReturn("gpt-4o-mini");
        when(staged.name()).thenReturn("gpt-4o-mini");
        when(oneShot.name()).thenReturn("gpt-4o-mini");
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(CONDITIONS, 8, 9));
        when(staged.call(anyString(), anyString())).thenReturn(new Answer(invalid, 20, 11));
        String combined = "{\"interpretation\":" + CONDITIONS + ",\"plan\":" + invalid + "}";
        when(oneShot.call(anyString(), anyString())).thenReturn(new Answer(combined, 20, 12));

        var joint = run("A1", "LIVE");
        var split = run("A4", "LIVE");
        var solved = run("A2", "LIVE");

        assertThat(joint.metrics()).containsEntry("feasible", 0.0).containsEntry("violation_arrival", 1.0)
                .containsEntry("preference_satisfaction", 0.5).doesNotContainKey("condition_satisfaction");
        assertThat(split.metrics()).containsEntry("feasible", 0.0).containsEntry("condition_satisfaction", 0.5);
        assertThat(solved.metrics()).containsEntry("feasible", 1.0).containsEntry("condition_satisfaction", 1.0);
        var requests = ArgumentCaptor.forClass(AiCallMapper.Call.class);
        verify(ledger, times(3)).reserve(requests.capture());
        assertThat(requests.getAllValues()).extracting(AiCallMapper.Call::getPurpose)
                .containsExactly("PLAN_A1", "INTERPRET", "PLAN_A4");
        var payload = ArgumentCaptor.forClass(String.class);
        verify(staged).call(anyString(), payload.capture());
        assertThat(payload.getValue()).contains("travelMinutes", "hours", "weather", "conditions", "90")
                .doesNotContain("labels", "fixedResponse", "exclusions", "sourceSpan");
    }

    @Test
    void stopsBeforeSecondChargeWhenEvidenceLimitIsExceeded() {
        when(interpreter.name()).thenReturn("gpt-4o-mini");
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(
                CONDITIONS.replace("꼭", "다른 카드"), 14, 12));
        var split = run("A4", "LIVE");
        assertThat(split.failure()).isEqualTo("EVIDENCE_LIMIT");
        assertThat(split.metrics()).containsEntry("unsupported_evidence_rate", 0.5)
                .containsEntry("interpretation_f1", 2.0 / 3).doesNotContainKeys("feasible", "condition_satisfaction");
        assertThat(shared.get()).isNotNull();
        verify(ledger).reserve(any());
        verify(staged, never()).call(anyString(), anyString());
    }

    @Test
    void missingInputOrTamperedReferencesCannotTriggerANewInterpretation() {
        assertThatIllegalArgumentException().isThrownBy(() -> run("A2", "REPLAY"));
        assertThatIllegalArgumentException().isThrownBy(() -> run("A4", "REPLAY"));
        run("A2", "FIXED");
        var saved = shared.get();
        shared.set(saved.replace("\"minutes\":90", "\"minutes\":95"));
        assertThatIllegalArgumentException().isThrownBy(() -> run("A2", "REPLAY"));
        shared.set(saved.replace("\"cardId\":1", "\"cardId\":999"));
        assertThatIllegalArgumentException().isThrownBy(() -> run("A2", "REPLAY"));
        verifyNoInteractions(ledger, interpreter, staged, oneShot);
    }

    @Test
    void noDenominatorIsNotReportedAsAZero() {
        answers = new DevAnswers("DRAFT", json.readTree("[]"), Map.of(), Map.of());
        when(interpreter.name()).thenReturn("gpt-4o-mini");
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer("{\"constraints\":[]}", 9, 10));
        var result = run("A2", "LIVE");
        assertThat(result.scores()).containsExactly("feasible");
        assertThat(result.metrics()).doesNotContainKeys("condition_satisfaction", "preference_satisfaction",
                "must_visit_rate", "interpretation_f1", "unsupported_evidence_rate");
    }

    @Test
    void paidFailureDoesNotFallbackOrRetry() {
        when(staged.name()).thenReturn("gpt-4o-mini");
        when(interpreter.name()).thenReturn("gpt-4o-mini");
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(CONDITIONS, 8, 9));
        when(staged.call(anyString(), anyString())).thenThrow(new IllegalStateException());
        var result = run("A4", "LIVE");
        assertThat(result.failure()).isEqualTo("MODEL_FAILED");
        assertThat(result.metrics()).doesNotContainKey("feasible");
        verify(ledger, times(2)).reserve(any());
        assertThat(shared.get()).isNotNull();
    }
}
