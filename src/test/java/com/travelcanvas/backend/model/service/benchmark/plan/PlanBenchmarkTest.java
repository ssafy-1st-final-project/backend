package com.travelcanvas.backend.model.service.benchmark.plan;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.ai.AiModel.Answer;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.benchmark.BenchmarkResult;
import com.travelcanvas.backend.model.service.benchmark.DevAnswers;
import com.travelcanvas.backend.model.service.benchmark.DevDataset;
import com.travelcanvas.backend.model.service.benchmark.DevScenario;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompts;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompts.Snapshot;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.eval.PlanScorer;
import com.travelcanvas.backend.model.service.planner.ItineraryPlanner;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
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
    private final JsonMapper json = JsonMapper.builder().build();
    private final AiCallMapper ledger = mock(AiCallMapper.class);
    private final ConstraintModel interpreter = mock(ConstraintModel.class);
    private final AtomicReference<String> archive = new AtomicReference<>();
    private Snapshot fixed;
    private Snapshot live;
    private PlanBenchmark benchmark;
    private DevScenario scenario;
    private DevAnswers answers;

    @BeforeEach
    void setup() throws IOException {
        when(ledger.totalCost("GMS")).thenReturn(BigDecimal.ZERO);
        when(interpreter.name()).thenReturn(AiProvider.GMS.getModel());
        doAnswer(invocation -> {
            invocation.<AiCallMapper.Call>getArgument(0).setId(20L);
            return null;
        }).when(ledger).reserve(any());
        var calls = new AiCallRunner(ledger, AiProvider.GMS, BigDecimal.valueOf(1000));
        var validator = new ConstraintValidator(json);
        var solver = new ItineraryPlanner();
        var gateway = new PlanGateway(Optional.of(interpreter), calls, validator, json);
        var prompt = new ConstraintPrompt();
        fixed = new ConstraintPrompts(prompt).builtin();
        var system = fixed.system() + "추가 안내";
        live = new Snapshot(fixed.name(), 2, "LANGFUSE", prompt.hash(system), system, fixed.schema());
        benchmark = new PlanBenchmark(gateway, solver, validator,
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
                json.readTree(CONDITIONS), List.of());
        answers = new DevAnswers("DRAFT", scenario.fixedResponse().get("constraints"),
                Map.of(2L, "NO_LOCATION"));
    }

    private BenchmarkResult run(String mode) {
        return evaluate(mode, "REPLAY".equals(mode) ? archive.get() : null, "LIVE".equals(mode) ? live : fixed);
    }

    private BenchmarkResult evaluate(String mode, String saved, Snapshot prompt) {
        try (var tracing = AiTracing.local();
             var trace = tracing.start("plan-eval", AiTracing.Source.TEAM_SYNTHETIC, "A2", "test-run")) {
            return benchmark.run(scenario, () -> answers, mode, null, saved, archive::set, trace, prompt);
        }
    }

    @Test
    void dev06CountsQuotedDurationAsAnExtraConditionInsteadOfAnEvidenceFailure() {
        var dataset = new DevDataset(json);
        scenario = dataset.scenario("dev06");
        answers = dataset.answers("dev06");
        // 실제 호출에서 관찰한 120분 제안을 모의 응답으로 재현한다. 정답 초안은 이 질문을 UNSUPPORTED로 둔다.
        var raw = """
                {"constraints":[
                  {"cardId":1,"type":"WEATHER","params":{"weather":"CLEAR"},"sourceSpan":"맑아야 갈 거야"},
                  {"cardId":2,"type":"TIME_WINDOW","params":{"start":"11:00","end":"14:00"},"sourceSpan":"점심 먹으러 여기"},
                  {"cardId":3,"type":"TIME_WINDOW","params":{"start":"15:00","end":"17:00"},"sourceSpan":"15:00~17:00"},
                  {"cardId":4,"type":"DURATION","params":{"minutes":120},"sourceSpan":"두 시간은 괜찮을까?"},
                  {"cardId":5,"type":"MUST_VISIT","params":{},"sourceSpan":"여긴 꼭"}
                ]}
                """;
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(raw, 8, 9));
        var result = run("LIVE");
        assertThat(result.failure()).isNull();
        assertThat(result.metrics()).containsEntry("proposed", 5.0).containsEntry("rejected_evidence", 0.0)
                .containsEntry("matched_conditions", 4.0).containsEntry("missing", 0.0).containsEntry("extra", 1.0);
        assertThat(result.detail().visits()).isNotEmpty();
    }

    @Test
    void dinnerAndEveningHaveOneMeaningInBothTheAnswerAndTheActualSchedule() {
        var dataset = new DevDataset(json);
        scenario = dataset.scenario("dev09");
        answers = dataset.answers("dev09");
        var raw = """
                {"constraints":[
                  {"cardId":1,"type":"MEAL_SLOT","params":{"slot":"LUNCH"},"sourceSpan":"점심으로"},
                  {"cardId":2,"type":"MEAL_SLOT","params":{"slot":"DINNER"},"sourceSpan":"저녁에"},
                  {"cardId":2,"type":"TIME_WINDOW","params":{"start":"17:00","end":"21:00"},"sourceSpan":"저녁에"},
                  {"cardId":2,"type":"DURATION","params":{"minutes":120},"sourceSpan":"2시간"},
                  {"cardId":3,"type":"MEAL_SLOT","params":{"slot":"BREAKFAST"},"sourceSpan":"아침식사"},
                  {"cardId":4,"type":"DAY_PIN","params":{"day":2},"sourceSpan":"둘째 날"},
                  {"cardId":4,"type":"TIME_WINDOW","params":{"start":"12:00","end":"17:00"},"sourceSpan":"오후"}
                ]}
                """;
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(raw, 8, 9));
        var result = run("LIVE");
        assertThat(result.metrics()).containsEntry("conditions", 6.0).containsEntry("matched_conditions", 6.0)
                .containsEntry("missing", 0.0).containsEntry("extra", 0.0).containsEntry("interpretation_f1", 1.0)
                .containsEntry("delivered", 6.0).containsEntry("satisfied", 2.0).containsEntry("reflected", 2.0)
                .containsEntry("preference_satisfaction", 2.0 / 6).containsEntry("achievable_conditions", 2.0)
                .containsEntry("achievable_reflected", 2.0).containsEntry("achievable_satisfaction", 1.0);
        assertThat(result.detail().expected()).isEqualTo(result.detail().extracted());
        assertThat(archive.get()).doesNotContain("MEAL_SLOT");
        assertThat(result.detail().exclusions()).extracting(Benchmark.Exclusion::reasonCode)
                .containsExactly("WINDOW_CONFLICT", "WINDOW_CONFLICT", "NO_TIME", "NO_LOCATION");
        assertThat(result.detail().exclusions().get(1).reasonText()).contains("60분", "120분");
        assertThat(run("REPLAY").detail()).isEqualTo(result.detail());
    }

    @Test
    void excludesOnlyTheUnreachableRequiredStopFromDev10VisitRate() {
        var dataset = new DevDataset(json);
        scenario = dataset.scenario("dev10");
        answers = dataset.answers(scenario.id());

        // 관음사는 왕복 40분과 관람 60분이 필요하다. 나머지 네 곳은 각각 90분 안에 다녀올 수 있다.
        assertThat(answers.exclusions()).containsEntry(5L, "NO_TIME").doesNotContainKeys(1L, 2L, 3L, 4L);
        var result = run("FIXED");
        assertThat(result.failure()).isNull();
        assertThat(result.metrics()).containsEntry("must_possible", 4.0).containsEntry("must_included", 2.0)
                .containsEntry("must_visit_rate", 0.5).containsEntry("expected_conditions", 6.0)
                .containsEntry("achievable_conditions", 3.0);
    }

    @Test
    void fixedOutputsAndFreeReplayUseNoLedgerAndMeasureOnlyApplicableMetrics() {
        var solved = run("FIXED");
        assertThat(solved.metrics()).containsEntry("condition_satisfaction", 1.0)
                .containsEntry("exclusion_accuracy", 1.0).containsEntry("travel_minutes", 23.0)
                .containsEntry("interpretation_f1", 1.0).containsEntry("preference_satisfaction", 1.0);
        assertThat(solved.scores()).containsExactlyInAnyOrder("feasible", "preference_satisfaction",
                "condition_satisfaction", "interpretation_f1", "unsupported_evidence_rate");
        assertThat(archive.get()).contains("DURATION", "90").doesNotContain("sourceSpan", "머물기", "nameDesc");
        var replay = run("REPLAY");
        assertThat(replay.scheduleHash()).isEqualTo(solved.scheduleHash());
        assertThat(replay.detail()).isEqualTo(solved.detail());
        assertThat(replay.scores()).containsExactlyInAnyOrder("feasible", "preference_satisfaction",
                "condition_satisfaction");
        verifyNoInteractions(ledger, interpreter);
    }

    @Test
    void readsTheOriginalTeamArchiveWithoutRewritingOrBilling() throws IOException {
        var dev = new DevDataset(json);
        scenario = dev.scenario("dev01");
        answers = dev.answers("dev01");
        var saved = new ClassPathResource("legacy-benchmark/interpretation.json")
                .getContentAsString(StandardCharsets.UTF_8);
        archive.set(saved);
        var result = run("REPLAY");
        assertThat(result.scheduleHash()).hasSize(64);
        assertThat(result.metrics()).containsEntry("conditions", 4.0).containsEntry("matched_conditions", 3.0)
                .containsEntry("extra", 1.0).containsEntry("missing", 0.0);
        assertThat(archive.get()).isEqualTo(saved);
        verifyNoInteractions(ledger, interpreter);
    }

    @Test
    void separatesSolverComplianceFromTheOriginalTravelersPreferences() throws IOException {
        var dev = new DevDataset(json);
        scenario = dev.scenario("dev01");
        // 과거 4조건 실험의 100%와 75%를 당시의 정답으로 재현한다.
        var original = new ClassPathResource("legacy-benchmark/dev01-answers.json");
        answers = json.readValue(original.getContentAsByteArray(), DevAnswers.class);
        var rows = scenario.fixedResponse().required("constraints");
        var raw = json.writeValueAsString(Map.of("constraints", List.of(rows.get(0), rows.get(2))));
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(raw, 8, 9));

        var result = run("LIVE");
        assertThat(result.metrics()).containsEntry("conditions", 2.0).containsEntry("matched_conditions", 2.0)
                .containsEntry("missing", 2.0).containsEntry("extra", 0.0)
                .containsEntry("interpretation_f1", 2.0 / 3).containsEntry("expected_conditions", 4.0)
                .containsEntry("delivered", 2.0).containsEntry("satisfied", 2.0)
                .containsEntry("condition_satisfaction", 1.0).containsEntry("reflected", 3.0)
                .containsEntry("preference_satisfaction", 0.75);
        var detail = result.detail();
        assertThat(detail.cards()).hasSize(5).extracting(Benchmark.Card::nameDesc).contains("둘째 날에 가자");
        assertThat(detail.expected()).extracting(Benchmark.Rule::satisfied).containsExactly(true, true, true, false);
        assertThat(detail.extracted()).extracting(Benchmark.Rule::satisfied).containsExactly(true, true);
        assertThat(detail.visits()).hasSize(4).allSatisfy(visit -> {
            assertThat(visit.date()).isNotNull();
            assertThat(visit.arriveAt()).isBefore(visit.departAt());
        });
        // 관덕정 날짜가 해석에서 빠져도 dev01의 방문 네 곳을 이틀에 나눈다.
        var first = scenario.trip().startDate();
        assertThat(detail.visits()).extracting(Benchmark.Visit::date)
                .containsExactly(first, first, first.plusDays(1), first.plusDays(1));
    }

    @Test
    void emphasisOnDurationOrWeatherDoesNotRequireVisitingThePlace() {
        var dev = new DevDataset(json);
        scenario = dev.scenario("dev01");
        answers = dev.answers(scenario.id());
        var duration = run("FIXED").detail().expected();
        assertThat(duration).filteredOn(rule -> rule.cardId() == 1L).singleElement().satisfies(rule -> {
            assertThat(rule.type()).isEqualTo("DURATION");
            assertThat(rule.params()).isEqualTo(Map.of("minutes", 75));
        });

        scenario = dev.scenario("dev18");
        answers = dev.answers(scenario.id());
        var weather = run("FIXED").detail().expected();
        assertThat(weather).filteredOn(rule -> rule.cardId() == 1L).singleElement().satisfies(rule -> {
            assertThat(rule.type()).isEqualTo("WEATHER");
            assertThat(rule.params()).isEqualTo(Map.of("weather", "CLEAR"));
        });
        assertThat(weather).filteredOn(rule -> rule.type().equals("MUST_VISIT"))
                .extracting(Benchmark.Rule::cardId).containsExactly(4L);
    }

    @Test
    void dev14RejectsTheUnlocatedWalkEvenWhenTheModelQuotesItExactly() {
        var dataset = new DevDataset(json);
        scenario = dataset.scenario("dev14");
        answers = dataset.answers(scenario.id());
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer("""
                {"constraints":[
                  {"cardId":2,"type":"DAY_PIN","params":{"day":3},"sourceSpan":"셋째 날"},
                  {"cardId":7,"type":"NICE_TO_HAVE","params":{},"sourceSpan":"성산일출봉 산책"}
                ]}
                """, 15, 10));

        var result = run("LIVE");
        var payload = ArgumentCaptor.forClass(String.class);
        verify(interpreter).call(eq(live.system()), payload.capture());
        assertThat(json.readTree(payload.getValue()).size()).isEqualTo(6);
        assertThat(payload.getValue()).doesNotContain("성산일출봉 산책", "placeId");
        assertThat(result.failure()).isNull();
        assertThat(result.metrics()).containsEntry("proposed", 2.0).containsEntry("extra", 0.0)
                .containsEntry("delivered", 1.0).containsEntry("rejected_evidence", 0.0);
        assertThat(result.detail().cards()).hasSize(7).extracting(Benchmark.Card::cardId).contains(7L);
        assertThat(result.detail().extracted()).extracting(Benchmark.Rule::cardId).containsExactly(2L);
        assertThat(result.detail().visits()).extracting(Benchmark.Visit::cardId).doesNotContain(7L);
        assertThat(run("REPLAY").detail()).isEqualTo(result.detail());
    }

    @Test
    void skipsBillingWhenTheOnlyMemoHasNoLocation() {
        scenario = new DevScenario(scenario.id(), scenario.title(), scenario.members(), scenario.trip(),
                scenario.weather(), Map.of(1L, new DevScenario.Text(" ", "장소"), 2L, new DevScenario.Text("꼭 방문", null)),
                scenario.fixedResponse(), scenario.cards());
        var result = run("LIVE");
        assertThat(result.failure()).isEqualTo("NO_TEXT");
        assertThat(result.detail().cards()).hasSize(2);
        assertThat(archive.get()).isNull();
        verifyNoInteractions(ledger, interpreter);
    }

    @Test
    void repeatedLiveCallsNeverReuseEarlierInterpretations() {
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(CONDITIONS, 8, 9),
                new Answer(CONDITIONS.replace("MUST_VISIT", "NICE_TO_HAVE"), 12, 15));
        var first = run("LIVE");
        assertThat(first.metrics()).containsEntry("feasible", 1.0).containsEntry("interpretation_f1", 1.0);
        assertThat(archive.get()).contains(live.hash(), "LANGFUSE", live.name());
        assertThat(json.readTree(archive.get()).get("promptVersion").asInt()).isEqualTo(2);
        assertThatIllegalArgumentException().isThrownBy(() -> evaluate("LIVE", archive.get(), live));
        var second = run("LIVE");
        assertThat(second.metrics()).containsEntry("missing", 1.0).containsEntry("extra", 1.0)
                .containsEntry("interpretation_f1", 0.5);
        assertThat(second.detail().extracted()).isNotEqualTo(first.detail().extracted());
        var requests = ArgumentCaptor.forClass(AiCallMapper.Call.class);
        verify(ledger, times(2)).reserve(requests.capture());
        assertThat(requests.getAllValues()).extracting(AiCallMapper.Call::getPurpose)
                .containsExactly("INTERPRET", "INTERPRET");
        var payload = ArgumentCaptor.forClass(String.class);
        verify(interpreter, times(2)).call(eq(live.system()), payload.capture());
        assertThat(payload.getValue()).contains("nameDesc", "90분", "placeName")
                .doesNotContain("weather", "travelMinutes", "fixedResponse", "constraints", "exclusions", "sourceSpan");
    }

    @Test
    void stopsWhenInterpretationUsageIsMissing() {
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(CONDITIONS, 8, 0));
        var result = run("LIVE");
        assertThat(result.failure()).isEqualTo("UNKNOWN_USAGE");
        assertThat(result.metrics()).doesNotContainKey("plan_ms");
        assertThat(archive.get()).isNull();
        verify(ledger).reserve(any());
    }

    @Test
    void stopsBeforeSecondChargeWhenEvidenceLimitIsExceeded() {
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(
                CONDITIONS.replace("꼭", "다른 카드"), 14, 12));
        var result = run("LIVE");
        assertThat(result.failure()).isEqualTo("EVIDENCE_LIMIT");
        assertThat(result.metrics()).containsEntry("unsupported_evidence_rate", 0.5)
                .containsEntry("interpretation_f1", 2.0 / 3).doesNotContainKeys("feasible", "condition_satisfaction");
        assertThat(result.detail().extracted()).hasSize(1);
        assertThat(archive.get()).isNotNull();
        verify(ledger).reserve(any());
    }

    @Test
    void exactlyFivePercentOfUnsupportedEvidenceDoesNotStopTheRun() {
        var rows = scenario.fixedResponse().required("constraints");
        var valid = rows.get(0).toString();
        var invalid = valid.replace("꼭", "다른 카드");
        String raw = "{\"constraints\":[" + (valid + ",").repeat(19) + invalid + "]}";
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(raw, 17, 55));
        var result = run("LIVE");
        assertThat(result.failure()).isNull();
        assertThat(result.metrics()).containsEntry("unsupported_evidence_rate", 0.05)
                .containsEntry("proposed", 20.0).containsEntry("delivered", 1.0)
                .containsEntry("condition_satisfaction", 1.0);
    }

    @Test
    void scoringConflictingConditionsDoesNotInventVisitsOrReflection() {
        String raw = """
                {"constraints":[
                    {"cardId":1,"type":"WEATHER","params":{"weather":"RAIN"},"sourceSpan":"꼭"},
                    {"cardId":1,"type":"WEATHER","params":{"weather":"CLEAR"},"sourceSpan":"꼭"}
                ]}
                """;
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(raw, 9, 10));
        var result = run("LIVE");
        assertThat(result.failure()).isEqualTo("CONFLICT");
        assertThat(result.metrics()).containsEntry("feasible", 0.0).containsEntry("conflict_count", 2.0)
                .doesNotContainKeys("condition_satisfaction", "preference_satisfaction", "visited",
                        "achievable_satisfaction", "achievable_conditions", "achievable_reflected");
        assertThat(result.detail().visits()).isEmpty();
        assertThat(result.detail().expected()).allMatch(rule -> rule.satisfied() == null);
        assertThat(result.detail().extracted()).hasSize(2).allMatch(rule -> rule.satisfied() == null);
        assertThat(result.scheduleHash()).isNull();
    }

    @Test
    void missingInputOrTamperedReferencesCannotTriggerANewInterpretation() {
        assertThatIllegalArgumentException().isThrownBy(() -> run("REPLAY"));
        run("FIXED");
        var saved = archive.get();
        archive.set(saved.replace("\"minutes\":90", "\"minutes\":95"));
        assertThatIllegalArgumentException().isThrownBy(() -> run("REPLAY"));
        archive.set(saved.replace("\"cardId\":1", "\"cardId\":999"));
        assertThatIllegalArgumentException().isThrownBy(() -> run("REPLAY"));
        archive.set(saved);
        scenario = new DevDataset(json).scenario("dev01");
        assertThatIllegalArgumentException().isThrownBy(() -> run("REPLAY"));
        verifyNoInteractions(ledger, interpreter);
    }

    @Test
    void noDenominatorIsNotReportedAsAZero() {
        answers = new DevAnswers("DRAFT", json.readTree("[]"), Map.of());
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer("{\"constraints\":[]}", 9, 10));
        var result = run("LIVE");
        assertThat(result.scores()).containsExactly("feasible");
        assertThat(result.metrics()).doesNotContainKeys("condition_satisfaction", "preference_satisfaction",
                "must_visit_rate", "interpretation_f1", "unsupported_evidence_rate");
    }

    @Test
    void malformedOutputIsNotArchivedOrRetried() {
        when(interpreter.call(anyString(), anyString())).thenReturn(new Answer(CONDITIONS + "{}", 5, 10));
        var result = run("LIVE");
        assertThat(result.failure()).isEqualTo("INVALID_OUTPUT");
        assertThat(result.metrics()).doesNotContainKeys("feasible", "condition_satisfaction", "plan_ms");
        assertThat(archive.get()).isNull();
        verify(ledger).reserve(any());
    }

    @Test
    void paidFailureDoesNotFallbackOrRetry() {
        when(interpreter.call(anyString(), anyString())).thenThrow(new IllegalStateException());
        var result = run("LIVE");
        assertThat(result.failure()).isEqualTo("MODEL_FAILED");
        assertThat(result.metrics()).doesNotContainKey("feasible");
        verify(ledger).reserve(any());
        assertThat(archive.get()).isNull();
    }

    @Test
    void rejectsAnyLiveFallbackBeforeAReservation() {
        assertThat(evaluate("LIVE", null, fixed).failure()).isEqualTo("PROMPT_UNAVAILABLE");
        assertThat(evaluate("LIVE", null, null).failure()).isEqualTo("PROMPT_UNAVAILABLE");
        verifyNoInteractions(ledger, interpreter);
    }
}
