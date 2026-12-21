package com.travelcanvas.backend.config;

import com.travelcanvas.backend.model.service.tracing.AiTracing;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** 실제 응답 헤더와 연결된 추적 결과를 외부 전송 없이 검증한다. */
@TestConfiguration(proxyBeanMethods = false)
public class InMemoryTracingConfig {
    @Bean
    InMemorySpanExporter spans() {
        return InMemorySpanExporter.create();
    }

    @Bean
    @Primary
    AiTracing testTracing(InMemorySpanExporter spans) {
        var provider = SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(spans)).build();
        return new AiTracing(provider, AiTracingConfig::setTraceHeader);
    }
}
