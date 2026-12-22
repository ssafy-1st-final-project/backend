package com.travelcanvas.backend.model.service.constraint;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.dao.AiCallMapper.Call;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.ai.AiModel.Answer;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import static io.opentelemetry.api.common.AttributeKey.longKey;
import static io.opentelemetry.api.common.AttributeKey.stringKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConstraintInterpreterTest {
    private static final String METADATA = "langfuse.observation.metadata.";
    private static final List<Input> CARDS = List.of(new Input(7, "체험", "여기서 2시간", null));
    private final InMemorySpanExporter exporter = InMemorySpanExporter.create();
    private final AiTracing tracing = new AiTracing(SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build());
    private final AiCallMapper calls = mock(AiCallMapper.class);
    private final ConstraintModel model = mock(ConstraintModel.class);
    private ConstraintInterpreter interpreter;

    @BeforeEach
    void configure() throws Exception {
        when(model.name()).thenReturn("test-model");
        when(calls.totalCost("OPENAI")).thenReturn(BigDecimal.ZERO);
        doAnswer(invocation -> {
            invocation.<Call>getArgument(0).setId(13L);
            return null;
        }).when(calls).reserve(any());
        interpreter = interpreterWith(Optional.of(model));
    }

    private ConstraintInterpreter interpreterWith(Optional<ConstraintModel> activeModel) throws Exception {
        var json = JsonMapper.builder().build();
        return new ConstraintInterpreter(activeModel, new ConstraintValidator(json),
                new ConstraintPrompts(new ConstraintPrompt()),
                new AiCallRunner(calls, AiProvider.OPENAI, BigDecimal.ONE), json);
    }

    private ConstraintInterpreter.Result interpret(List<Input> cards) {
        try (var trace = tracing.start("plan")) {
            return interpreter.interpret(9, cards, 2, trace);
        }
    }

    @AfterEach
    void close() {
        tracing.close();
    }

    @Test
    void correctedRetryReplacesDefaultDurationAndLinksBothAttemptsToThePrivateTrace() {
        when(model.call(anyString(), anyString())).thenReturn(new Answer("{}", 40, 4), new Answer("""
                {"constraints":[{"cardId":7,"type":"DURATION","params":{"minutes":120},"sourceSpan":"2시간"}]}
                """, 60, 20));
        var result = interpret(CARDS);
        assertThat(result.reason()).isNull();
        assertThat(result.conditions()).containsExactly(new Condition("DURATION", 7, Map.of("minutes", 120), "2시간"));
        var attempts = ArgumentCaptor.forClass(Call.class);
        verify(calls, times(2)).reserve(attempts.capture());
        assertThat(attempts.getAllValues()).extracting(Call::getPromptHash).doesNotHaveDuplicates();
        var spans = exporter.getFinishedSpanItems();
        var traceId = spans.getLast().getTraceId();
        assertThat(attempts.getAllValues()).extracting(Call::getTraceId).containsOnly(traceId);
        assertThat(spans).extracting(SpanData::getName).containsExactly(
                "category-rules", "INTERPRET", "validate", "INTERPRET", "validate", "plan");
        assertThat(spans).extracting(SpanData::getTraceId).containsOnly(traceId);
        assertThat(spans.get(2).getAttributes().get(longKey(METADATA + "accepted_count"))).isNull();
        assertThat(spans.get(4).getAttributes().get(longKey(METADATA + "accepted_duration"))).isEqualTo(1L);
        assertThat(spans.get(4).getAttributes().get(longKey(METADATA + "proposed_must_visit"))).isZero();
        assertThat(spans).allSatisfy(span -> assertThat(span.getAttributes().toString())
                .doesNotContain("2시간", "sourceSpan", "cardId", "nameDesc"));
    }

    @Test
    void validEmptyResponseRecordsZeroCountsWithoutRetry() {
        when(model.call(anyString(), anyString())).thenReturn(new Answer("""
                {"constraints":[]}
                """, 40, 5));

        assertThat(interpret(CARDS).reason()).isNull();
        verify(model).call(anyString(), anyString());
        assertThat(exporter.getFinishedSpanItems()).filteredOn(span -> span.getName().equals("validate"))
                .singleElement().satisfies(span -> {
                    var attributes = span.getAttributes();
                    assertThat(attributes.get(longKey(METADATA + "proposed_count"))).isZero();
                    assertThat(attributes.get(longKey(METADATA + "proposed_must_visit"))).isZero();
                    assertThat(attributes.get(longKey(METADATA + "accepted_count"))).isZero();
                    assertThat(attributes.get(longKey(METADATA + "rejected_schema"))).isZero();
                });
    }

    @Test
    void invalidEnvelopeAndTruncatedRetryReportErrorsWithoutCounts() {
        when(model.call(anyString(), anyString())).thenReturn(new Answer("""
                {"constraints":[{"cardId":7,"type":"MUST_VISIT","params":{},"sourceSpan":"여기서"}],"extra":true}
                """, 40, 20), new Answer("""
                {"constraints":[{"cardId":7,"type":"MUST_VISIT"
                """, 40, 10));

        assertThat(interpret(CARDS).reason()).isEqualTo("INVALID_OUTPUT");
        verify(model, times(2)).call(anyString(), anyString());
        assertThat(exporter.getFinishedSpanItems()).filteredOn(span -> span.getName().equals("validate"))
                .hasSize(2).allSatisfy(span -> {
                    assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
                    assertThat(span.getAttributes().get(stringKey("error.type"))).isEqualTo("INVALID_OUTPUT");
                    assertThat(span.getAttributes().asMap().keySet()).noneMatch(key ->
                            key.getKey().startsWith(METADATA + "proposed_")
                                    || key.getKey().startsWith(METADATA + "accepted_")
                                    || key.getKey().startsWith(METADATA + "rejected_"));
                });
    }

    @Test
    void countsRejectionsByReasonAndTypeBeforeAddingCategoryDefaults() {
        var cards = List.of(new Input(7, "체험", "셋째 날 꼭 방문", null));
        when(model.call(anyString(), anyString())).thenReturn(new Answer("""
                {"constraints":[
                  {"cardId":7,"type":"MUST_VISIT","params":{},"sourceSpan":"꼭 방문"},
                  {"cardId":7,"type":"MUST_VISIT","params":{},"sourceSpan":"꼭 방문"},
                  {"cardId":7,"type":"MUST_VISIT","params":{},"sourceSpan":"없는 인용"},
                  {"cardId":192837465,"type":"AVOID","params":{},"sourceSpan":"꼭 방문"},
                  {"cardId":7,"type":"DAY_PIN","params":{"day":3},"sourceSpan":"셋째 날"}
                ]}
                """, 60, 120));
        var result = interpret(cards);
        assertThat(result.conditions()).containsExactly(new Condition("MUST_VISIT", 7, Map.of(), "꼭 방문"),
                new Condition("DURATION", 7, Map.of("minutes", 90), null));
        var spans = exporter.getFinishedSpanItems();
        var validation = spans.stream().filter(span -> span.getName().equals("validate"))
                .findFirst().orElseThrow().getAttributes();
        assertThat(validation.get(longKey(METADATA + "proposed_count"))).isEqualTo(5L);
        assertThat(validation.get(longKey(METADATA + "accepted_count"))).isEqualTo(1L);
        assertThat(validation.get(longKey(METADATA + "proposed_must_visit"))).isEqualTo(3L);
        assertThat(validation.get(longKey(METADATA + "accepted_must_visit"))).isEqualTo(1L);
        assertThat(validation.get(longKey(METADATA + "accepted_duration"))).isZero();
        assertThat(validation.get(longKey(METADATA + "rejected_evidence"))).isEqualTo(1L);
        assertThat(validation.get(longKey(METADATA + "rejected_duplicate"))).isEqualTo(1L);
        assertThat(validation.get(longKey(METADATA + "rejected_missing_card"))).isEqualTo(1L);
        assertThat(validation.get(longKey(METADATA + "rejected_range"))).isEqualTo(1L);
        assertThat(spans.toString()).doesNotContain("셋째 날", "꼭 방문", "없는 인용", "192837465");
    }

    @Test
    void schemaFailureRejectsWholeAttemptWithoutUsingUnknownTypeAsKey() {
        when(model.call(anyString(), anyString())).thenReturn(new Answer("""
                {"constraints":[
                  {"cardId":7,"type":"MUST_VISIT","params":{},"sourceSpan":"여기서"},
                  {"cardId":7,"type":"private-value","params":{},"sourceSpan":"여기서"}
                ]}
                """, 40, 40));
        var result = interpret(CARDS);
        assertThat(result.reason()).isEqualTo("INVALID_OUTPUT");
        var spans = exporter.getFinishedSpanItems();
        assertThat(spans).filteredOn(span -> span.getName().equals("validate")).hasSize(2).allSatisfy(span -> {
            var attributes = span.getAttributes();
            assertThat(attributes.get(longKey(METADATA + "proposed_must_visit"))).isEqualTo(1L);
            assertThat(attributes.get(longKey(METADATA + "accepted_must_visit"))).isZero();
            assertThat(attributes.get(longKey(METADATA + "rejected_schema"))).isEqualTo(2L);
        });
        assertThat(spans.toString()).doesNotContain("private-value", "여기서");
    }

    @Test
    void distinguishesDisabledModelFromEmptyText() throws Exception {
        interpreter = interpreterWith(Optional.empty());
        assertThat(interpret(CARDS).reason()).isEqualTo("AI_DISABLED");
        assertThat(interpret(List.of(new Input(7, "체험", null, null))).reason()).isEqualTo("NO_TEXT");
        var roots = exporter.getFinishedSpanItems().stream().filter(span -> span.getName().equals("plan")).toList();
        assertThat(roots).allSatisfy(root ->
                assertThat(root.getAttributes().get(longKey(METADATA + "candidate_count"))).isEqualTo(1L));
    }

    @Test
    void budgetIsCheckedAgainBeforeRetry() {
        when(calls.totalCost("OPENAI")).thenReturn(BigDecimal.ZERO, BigDecimal.ONE);
        when(model.call(anyString(), anyString())).thenReturn(new Answer("{}", 10, 2));
        var result = interpret(CARDS);
        assertThat(result.reason()).isEqualTo("BUDGET_BLOCKED");
        assertThat(result.conditions()).containsExactly(new Condition("DURATION", 7, Map.of("minutes", 90), null));
        verify(model).call(anyString(), anyString());
        verify(calls).complete(eq(13L), eq(10), eq(2), eq(new BigDecimal("0.000040")), anyLong(), eq("INVALID_OUTPUT"));
    }

    @Test
    void timeoutRetainsReservationAndDoesNotRetryOrRecordExceptionText() {
        when(model.call(anyString(), anyString())).thenThrow(new IllegalStateException("sensitive text"));
        var result = interpret(CARDS);
        assertThat(result.reason()).isEqualTo("MODEL_FAILED");
        verify(model).call(anyString(), anyString());
        var attempt = ArgumentCaptor.forClass(Call.class);
        verify(calls).reserve(attempt.capture());
        var cost = attempt.getValue().getCost();
        assertThat(cost).isPositive();
        verify(calls).complete(eq(13L), eq(0), eq(0), eq(cost), anyLong(), eq("FAILED"));
        assertThat(exporter.getFinishedSpanItems().toString()).doesNotContain("sensitive text");
    }
}
