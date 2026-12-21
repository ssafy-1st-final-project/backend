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
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Slf4j
@Configuration(proxyBeanMethods = false)
class AiTracingConfig {
    private static final String DEFAULT_BASE = "https://cloud.langfuse.com";
    private static final Set<String> CLOUD_HOSTS = Set.of(DEFAULT_BASE, "https://us.cloud.langfuse.com",
            "https://jp.cloud.langfuse.com", "https://hipaa.cloud.langfuse.com");

    /** 키가 없거나 테스트 중이면 전송기를 생성하지 않는다. 인증 정보는 지정된 클라우드로만 보낸다. */
    @Bean
    AiTracing aiTracing(Environment env) {
        String publicKey = setting(env, "LANGFUSE_PUBLIC_KEY", "");
        String secretKey = setting(env, "LANGFUSE_SECRET_KEY", "");
        String base = setting(env, "LANGFUSE_BASE_URL", DEFAULT_BASE).replaceFirst("/$", "");
        if (env.matchesProfiles("test-db") || publicKey.isBlank() || secretKey.isBlank()
                || !CLOUD_HOSTS.contains(base)) {
            log.info("Langfuse export disabled. Issuing local trace IDs only.");
            return AiTracing.local(AiTracingConfig::setTraceHeader);
        }
        log.info("Langfuse export enabled for {}", base);
        return exporting(base, publicKey, secretKey);
    }

    /** Spring Properties에서는 Langfuse 발급 화면의 따옴표가 값에 포함된다. */
    private static String setting(Environment env, String key, String fallback) {
        String value = env.getProperty(key, fallback).strip();
        if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"")
                || value.startsWith("'") && value.endsWith("'"))) {
            return value.substring(1, value.length() - 1).strip();
        }
        return value;
    }

    /** 브라우저에서 같은 호출을 찾을 수 있게 서버가 발급한 ID만 응답한다. */
    private static void setTraceHeader(String id) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request) {
            var response = request.getResponse();
            if (response != null && !response.isCommitted()) {
                response.setHeader("X-Trace-Id", id);
            }
        }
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
        return new AiTracing(provider, AiTracingConfig::setTraceHeader);
    }
}
