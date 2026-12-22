package com.travelcanvas.backend.model.service.tracing;

import java.util.function.Consumer;
import java.util.regex.Pattern;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanId;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceId;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/** 전용 공급자를 사용해 자동 수집된 HTTP·DB 스팬과 요청의 외부 추적 문맥을 배제한다. */
@RequiredArgsConstructor
public final class AiTracing implements AutoCloseable {
    private static final String SCOPE = "travel-canvas.ai";
    private final SdkTracerProvider provider;
    private final Consumer<String> onTrace;

    public AiTracing(SdkTracerProvider provider) {
        this(provider, ignored -> { });
    }

    public enum Source { REAL_USER, EXTERNAL_AUTHOR, TEAM_SYNTHETIC }
    public enum Failure { FAILED, INVALID_OUTPUT, BUDGET_BLOCKED }

    /** 외부 전송을 끄더라도 비용 장부에 남길 트레이스 ID는 발급한다. */
    public static AiTracing local() {
        return local(ignored -> { });
    }

    public static AiTracing local(Consumer<String> onTrace) {
        // 처리기가 없으면 SDK가 ID를 만들지 않는다. 전송 대상과 샘플링을 모두 끄고 ID만 만든다.
        var processor = SimpleSpanProcessor.create(SpanExporter.composite());
        return new AiTracing(SdkTracerProvider.builder().addSpanProcessor(processor)
                .setSampler(Sampler.alwaysOff()).build(), onTrace);
    }

    public Trace start(String name) {
        return start(name, Source.REAL_USER, null, null);
    }

    /** HTTP 헤더 대신 직전 조건 해석 때 서버가 저장한 부모 ID만 이어 받는다. */
    public Trace resumePlan(String traceId, String spanId) {
        if (traceId == null || spanId == null || !TraceId.isValid(traceId) || !SpanId.isValid(spanId)) {
            return start("plan");
        }
        var context = SpanContext.create(traceId, spanId, TraceFlags.getSampled(), TraceState.getDefault());
        var metadata = Attributes.builder().put("langfuse.trace.name", "plan")
                .put("langfuse.trace.metadata.data_origin", Source.REAL_USER.name()).build();
        var calculation = provider.get(SCOPE).spanBuilder("itinerary")
                .setParent(Context.root().with(Span.wrap(context))).setAllAttributes(metadata).startSpan();
        return new Trace(calculation, metadata, Source.REAL_USER);
    }

    /** 출처와 실행 정보를 달리 지정하는 경로는 서버 내부 평가 실행기에서만 사용한다. */
    public Trace start(String name, Source source, String method, String runId) {
        var metadata = Attributes.builder().put("langfuse.trace.name", name)
                .put("langfuse.trace.metadata.data_origin", source.name());
        if (method != null) {
            metadata.put("langfuse.trace.metadata.method", method);
        }
        if (runId != null) {
            metadata.put("langfuse.trace.metadata.run_id", runId);
        }
        var attributes = metadata.build();
        var root = provider.get(SCOPE).spanBuilder(name).setNoParent().setAllAttributes(attributes).startSpan();
        return new Trace(root, attributes, source);
    }

    @Override
    public void close() {
        provider.close();
    }

    public final class Trace extends Step {
        private final Context parent;
        private final Attributes metadata;
        private final Source source;

        private Trace(Span root, Attributes metadata, Source source) {
            super(root, false);
            this.parent = Context.root().with(root);
            this.metadata = metadata;
            this.source = source;
            onTrace.accept(traceId());
        }

        public String runId() {
            return metadata.get(AttributeKey.stringKey("langfuse.trace.metadata.run_id"));
        }

        public Step step(String name) {
            return new Step(child(name), false);
        }

        public Step generation(String name, String model, String promptFile, String promptHash) {
            var span = child(name).setAttribute("langfuse.observation.type", "generation")
                    .setAttribute("gen_ai.request.model", model)
                    .setAttribute("langfuse.observation.metadata.prompt_file", promptFile)
                    .setAttribute("langfuse.observation.metadata.prompt_hash", promptHash);
            return new Step(span, source == Source.TEAM_SYNTHETIC);
        }

        private Span child(String name) {
            return provider.get(SCOPE).spanBuilder(name).setParent(parent).setAllAttributes(metadata).startSpan();
        }
    }

    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Step implements AutoCloseable {
        private static final Pattern MEDIA = Pattern.compile(
                "(?i)data:\\s*image/|;base64,|/images/|\\.(?:png|jpe?g|webp|gif|heic|avif)\\b"
                        + "|\"(?:image\\w*|input_image|screenshot\\w*)\"\\s*:");
        private final Span span;
        private final boolean allowContent;

        public String traceId() {
            return span.getSpanContext().getTraceId();
        }

        public String spanId() {
            return span.getSpanContext().getSpanId();
        }

        public void usage(int inputTokens, int outputTokens) {
            span.setAttribute("gen_ai.usage.input_tokens", inputTokens);
            span.setAttribute("gen_ai.usage.output_tokens", outputTokens);
        }

        /** 실제로 버전을 확인한 호출만 Langfuse의 프롬프트에 연결한다. 원문은 속성에 넣지 않는다. */
        public void prompt(String name, Integer version, String source) {
            span.setAttribute("langfuse.observation.metadata.prompt_name", name);
            span.setAttribute("langfuse.observation.metadata.prompt_source", source);
            if (version != null) {
                span.setAttribute("langfuse.observation.metadata.prompt_version", version.longValue());
                span.setAttribute("langfuse.observation.prompt.name", name);
                span.setAttribute("langfuse.observation.prompt.version", version.longValue());
            }
        }

        /** 검증 결과는 서버에서 정한 항목별 건수와 사유 코드로만 기록한다. */
        public void count(String key, long value) {
            span.setAttribute("langfuse.observation.metadata." + key, value);
        }

        public void outcome(String code) {
            span.setAttribute("langfuse.observation.metadata.outcome", code);
        }

        /** 모델에 사용한 텍스트만 받는다. 합성 자료라도 이미지 표현이 섞이면 원문을 모두 생략한다. */
        public void content(String input, String output) {
            if (allowContent && input != null && output != null
                    && !MEDIA.matcher(input).find() && !MEDIA.matcher(output).find()) {
                span.setAttribute("langfuse.observation.input", input);
                span.setAttribute("langfuse.observation.output", output);
            }
        }

        public void fail() {
            fail(Failure.FAILED);
        }

        /** 공급자 예외와 검증 메시지에 카드 원문이 포함될 수 있어 코드만 기록한다. */
        public void fail(Failure reason) {
            span.setStatus(StatusCode.ERROR, reason.name());
            span.setAttribute("error.type", reason.name());
        }

        @Override
        public void close() {
            span.end();
        }
    }
}
