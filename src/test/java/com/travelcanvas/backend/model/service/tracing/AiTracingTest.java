package com.travelcanvas.backend.model.service.tracing;

import com.travelcanvas.backend.model.service.tracing.AiTracing.Failure;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Source;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static io.opentelemetry.api.common.AttributeKey.longKey;
import static io.opentelemetry.api.common.AttributeKey.stringKey;
import static org.assertj.core.api.Assertions.assertThat;

class AiTracingTest {
    private final InMemorySpanExporter exporter = InMemorySpanExporter.create();
    private final AiTracing tracing = new AiTracing(SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build());

    @AfterEach
    void close() {
        tracing.close();
    }

    @Test
    void resumesServerSideInterpretationWithoutCollectingContent() {
        String traceId;
        String spanId;
        try (var plan = tracing.start("plan")) {
            traceId = plan.traceId();
            spanId = plan.spanId();
        }
        try (var calculation = tracing.resumePlan(traceId, spanId)) {
            calculation.step("solver").close();
            calculation.step("explain").close();
        }
        var spans = exporter.getFinishedSpanItems();
        assertThat(spans).extracting(SpanData::getName).containsExactly("plan", "solver", "explain", "itinerary");
        assertThat(spans).extracting(SpanData::getTraceId).containsOnly(traceId);
        assertThat(spans.getLast().getParentSpanId()).isEqualTo(spanId);
        assertThat(spans.subList(1, 3)).extracting(SpanData::getParentSpanId)
                .containsOnly(spans.getLast().getSpanId());
    }

    @Test
    void recordsOnlyExplicitStepsWithOneTraceIdAndNoAmbientContext() {
        String traceId;
        String spanId;
        try (var other = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(InMemorySpanExporter.create())).build()) {
            var http = other.get("web").spanBuilder("HTTP").startSpan();
            try (var scope = http.makeCurrent(); var trace = tracing.start("arrange")) {
                traceId = trace.traceId();
                spanId = trace.spanId();
                assertThat(traceId).isNotEqualTo(http.getSpanContext().getTraceId());
                assertThat(Span.current()).isSameAs(http);
                trace.step("rules").close();
                try (var llm = trace.generation("classify", "stub", "arrange.txt", "abc")) {
                    llm.usage(7, 11);
                    llm.content("private input", "private output");
                }
                try (var validate = trace.step("validate")) {
                    validate.fail(Failure.INVALID_OUTPUT);
                }
            } finally {
                http.end();
            }
        }

        var spans = exporter.getFinishedSpanItems();
        assertThat(spans).extracting(SpanData::getName).containsExactly("rules", "classify", "validate", "arrange");
        assertThat(spans).extracting(SpanData::getTraceId).containsOnly(traceId);
        assertThat(spans.subList(0, 3)).extracting(SpanData::getParentSpanId).containsOnly(spanId);
        assertThat(spans.getLast().getParentSpanContext().isValid()).isFalse();
        assertThat(spans).allSatisfy(span -> {
            var source = span.getAttributes().get(stringKey("langfuse.trace.metadata.data_origin"));
            assertThat(source).isEqualTo("REAL_USER");
            assertThat(span.getAttributes().toString()).doesNotContain("private");
        });
        var attributes = spans.get(1).getAttributes();
        assertThat(attributes.get(stringKey("langfuse.observation.type"))).isEqualTo("generation");
        assertThat(attributes.get(stringKey("gen_ai.request.model"))).isEqualTo("stub");
        assertThat(attributes.get(stringKey("langfuse.observation.metadata.prompt_file"))).isEqualTo("arrange.txt");
        assertThat(attributes.get(stringKey("langfuse.observation.metadata.prompt_hash"))).isEqualTo("abc");
        assertThat(attributes.get(longKey("gen_ai.usage.input_tokens"))).isEqualTo(7);
        assertThat(attributes.get(longKey("gen_ai.usage.output_tokens"))).isEqualTo(11);
        assertThat(spans.get(2).getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(spans.get(2).getStatus().getDescription()).isEqualTo("INVALID_OUTPUT");
        assertThat(spans.get(2).getEvents()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void attachesContentOnlyForTeamSyntheticData(Source source) {
        try (var trace = tracing.start("plan", source, "A2", "dev-1");
             var generation = trace.generation("interpret", "stub", "interpret.txt", "abc")) {
            generation.content("합성 프롬프트", "합성 근거 문구");
        }
        var spans = exporter.getFinishedSpanItems();
        assertThat(spans).allSatisfy(span -> {
            var attrs = span.getAttributes();
            assertThat(attrs.get(stringKey("langfuse.trace.metadata.method"))).isEqualTo("A2");
            assertThat(attrs.get(stringKey("langfuse.trace.metadata.run_id"))).isEqualTo("dev-1");
            if (source == Source.TEAM_SYNTHETIC && span.getName().equals("interpret")) {
                assertThat(attrs.get(stringKey("langfuse.observation.input"))).isEqualTo("합성 프롬프트");
                assertThat(attrs.get(stringKey("langfuse.observation.output"))).isEqualTo("합성 근거 문구");
            } else {
                assertThat(attrs.toString()).doesNotContain("합성", "langfuse.observation.input",
                        "langfuse.observation.output");
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"data:image/png;base64,fake", "{\"imageUrl\":\"fake\"}", "/api/v1/images/fake",
            "https://example.org/fake.webp?width=120"})
    void skipsImageFieldsEvenForSyntheticData(String image) {
        try (var trace = tracing.start("plan", Source.TEAM_SYNTHETIC, "A2", "dev-1")) {
            try (var generation = trace.generation("interpret", "stub", "interpret.txt", "abc")) {
                generation.content(image, "output");
            }
            try (var generation = trace.generation("retry", "stub", "interpret.txt", "abc")) {
                generation.content("input", image);
            }
        }
        assertThat(exporter.getFinishedSpanItems()).allSatisfy(span ->
                assertThat(span.getAttributes().toString()).doesNotContain("fake", "langfuse.observation.input",
                        "langfuse.observation.output"));
    }
}
