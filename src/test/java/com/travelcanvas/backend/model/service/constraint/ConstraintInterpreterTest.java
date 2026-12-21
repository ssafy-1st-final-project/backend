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
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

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
    private static final List<Input> CARDS = List.of(new Input(7, "체험", "여기서 2시간", null));
    private final InMemorySpanExporter exporter = InMemorySpanExporter.create();
    private final AiTracing tracing = new AiTracing(SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build());
    private final AiCallMapper calls = mock(AiCallMapper.class);
    private final ConstraintModel model = mock(ConstraintModel.class);
    private ConstraintInterpreter interpreter;

    @BeforeEach
    void configure() throws Exception {
        var json = JsonMapper.builder().build();
        when(model.name()).thenReturn("test-model");
        when(calls.totalCost("OPENAI")).thenReturn(BigDecimal.ZERO);
        doAnswer(invocation -> {
            invocation.<Call>getArgument(0).setId(13L);
            return null;
        }).when(calls).reserve(any());
        interpreter = new ConstraintInterpreter(Optional.of(model), new ConstraintValidator(json),
                new ConstraintPrompt(),
                new AiCallRunner(calls, AiProvider.OPENAI, BigDecimal.ONE), json, tracing);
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
        var result = interpreter.interpret(9, CARDS, 2);
        assertThat(result.reason()).isNull();
        assertThat(result.conditions()).containsExactly(new Condition("DURATION", 7, Map.of("minutes", 120), "2시간"));
        var attempts = ArgumentCaptor.forClass(Call.class);
        verify(calls, times(2)).reserve(attempts.capture());
        assertThat(attempts.getAllValues()).extracting(Call::getPromptHash).doesNotHaveDuplicates();
        assertThat(attempts.getAllValues()).extracting(Call::getTraceId).containsOnly(result.traceId());
        var spans = exporter.getFinishedSpanItems();
        assertThat(spans).extracting(SpanData::getName).containsExactly(
                "category-rules", "INTERPRET", "validate", "INTERPRET", "validate", "plan");
        assertThat(spans).extracting(SpanData::getTraceId).containsOnly(result.traceId());
        assertThat(spans).allSatisfy(span -> assertThat(span.getAttributes().toString())
                .doesNotContain("2시간", "sourceSpan", "cardId", "nameDesc"));
    }

    @Test
    void budgetIsCheckedAgainBeforeRetry() {
        when(calls.totalCost("OPENAI")).thenReturn(BigDecimal.ZERO, BigDecimal.ONE);
        when(model.call(anyString(), anyString())).thenReturn(new Answer("{}", 10, 2));
        var result = interpreter.interpret(9, CARDS, 2);
        assertThat(result.reason()).isEqualTo("BUDGET_BLOCKED");
        assertThat(result.conditions()).containsExactly(new Condition("DURATION", 7, Map.of("minutes", 90), null));
        verify(model).call(anyString(), anyString());
        verify(calls).complete(eq(13L), eq(10), eq(2), eq(new BigDecimal("0.000040")), anyLong(), eq("INVALID_OUTPUT"));
    }

    @Test
    void timeoutRetainsReservationAndDoesNotRetryOrRecordExceptionText() {
        when(model.call(anyString(), anyString())).thenThrow(new IllegalStateException("sensitive text"));
        var result = interpreter.interpret(9, CARDS, 2);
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
