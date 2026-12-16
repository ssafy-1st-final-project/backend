package com.travelcanvas.backend.config;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;

import com.travelcanvas.backend.model.service.tracing.AiTracing;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
class AiTracingConfig {
    private static final String DEFAULT_BASE = "https://cloud.langfuse.com";
    private static final Set<String> CLOUD_HOSTS = Set.of(DEFAULT_BASE, "https://us.cloud.langfuse.com",
            "https://jp.cloud.langfuse.com", "https://hipaa.cloud.langfuse.com");

    /** 키가 없거나 테스트 중이면 전송기를 생성하지 않는다. 인증 정보는 지정된 클라우드로만 보낸다. */
    @Bean
    AiTracing aiTracing(Environment env) {
        String publicKey = env.getProperty("LANGFUSE_PUBLIC_KEY", "");
        String secretKey = env.getProperty("LANGFUSE_SECRET_KEY", "");
        String base = env.getProperty("LANGFUSE_BASE_URL", DEFAULT_BASE).strip().replaceFirst("/$", "");
        if (env.matchesProfiles("test-db") || publicKey.isBlank() || secretKey.isBlank()
                || !CLOUD_HOSTS.contains(base)) {
            return AiTracing.local();
        }
        return exporting(base, publicKey, secretKey);
    }

    /** 전송 지연이나 실패가 요청 처리에 영향을 주지 않도록 별도 큐에서 일괄 전송한다. */
    AiTracing exporting(String base, String publicKey, String secretKey) {
        byte[] credentials = (publicKey + ":" + secretKey).getBytes(StandardCharsets.UTF_8);
        var exporter = OtlpHttpSpanExporter.builder()
                .setEndpoint(base + "/api/public/otel/v1/traces")
                .addHeader("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials))
                .addHeader("x-langfuse-ingestion-version", "4")
                .setTimeout(Duration.ofSeconds(3))
                .build();
        var resource = Resource.create(Attributes.builder().put("service.name", "travel-canvas-backend").build());
        var provider = SdkTracerProvider.builder().setResource(resource)
                .addSpanProcessor(BatchSpanProcessor.builder(exporter).build()).build();
        return new AiTracing(provider);
    }
}
