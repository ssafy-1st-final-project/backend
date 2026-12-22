package com.travelcanvas.backend.config;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;
import java.util.function.Function;

import com.langfuse.client.LangfuseClient;
import com.travelcanvas.backend.model.service.benchmark.BenchmarkScores;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompts;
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

    /** 프롬프트 조회도 점수와 트레이스 전송에 쓰는 리전과 키 제한을 따른다. */
    @Bean
    ConstraintPrompts constraintPrompts(Environment env, ConstraintPrompt builtin) {
        var settings = new Settings(env::getProperty);
        boolean enabled = !env.matchesProfiles("test-db") && settings.enabled();
        var name = setting(env.getProperty("LANGFUSE_PROMPT_NAME"), ConstraintPrompts.DEFAULT_NAME);
        var ttl = Duration.ofSeconds(env.getProperty("LANGFUSE_PROMPT_CACHE_SECONDS", Long.class, 60L));
        var timeout = Duration.ofMillis(env.getProperty("LANGFUSE_PROMPT_TIMEOUT_MS", Long.class, 2000L));
        return new ConstraintPrompts(builtin, name, ttl, timeout, settings.base,
                enabled ? settings.publicKey : "", enabled ? settings.secretKey : "");
    }

    @Bean
    BenchmarkScores benchmarkScores(Environment env) {
        var settings = new Settings(env::getProperty);
        var client = !env.matchesProfiles("test-db") && settings.enabled()
                ? LangfuseClient.builder().url(settings.base).credentials(settings.publicKey, settings.secretKey)
                        .timeout(4).maxRetries(0).build()
                : null;
        return new BenchmarkScores(client, settings.base);
    }

    /** 키가 없거나 테스트 중이면 전송기를 생성하지 않는다. 인증 정보는 지정된 클라우드로만 보낸다. */
    @Bean
    AiTracing aiTracing(Environment env) {
        var settings = new Settings(env::getProperty);
        if (env.matchesProfiles("test-db") || !settings.enabled()) {
            log.info("Langfuse export disabled. Issuing local trace IDs only.");
            return AiTracing.local(AiTracingConfig::setTraceHeader);
        }
        log.info("Langfuse export enabled for {}", settings.base);
        return exporting(settings.base, settings.publicKey, settings.secretKey);
    }

    /** 서버 추적과 평가 점수 전송에 동일한 키 검사와 리전 허용 목록을 적용한다. */
    static final class Settings {
        final String publicKey;
        final String secretKey;
        final String base;

        Settings(Function<String, String> read) {
            publicKey = setting(read.apply("LANGFUSE_PUBLIC_KEY"), "");
            secretKey = setting(read.apply("LANGFUSE_SECRET_KEY"), "");
            base = setting(read.apply("LANGFUSE_BASE_URL"), DEFAULT_BASE).replaceFirst("/$", "");
        }

        boolean enabled() {
            return !publicKey.isBlank() && !secretKey.isBlank() && CLOUD_HOSTS.contains(base);
        }
    }

    /** Spring Properties에서는 Langfuse 발급 화면의 따옴표가 값에 포함된다. */
    private static String setting(String raw, String fallback) {
        String value = raw == null ? fallback : raw.strip();
        if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"")
                || value.startsWith("'") && value.endsWith("'"))) {
            return value.substring(1, value.length() - 1).strip();
        }
        return value;
    }

    /** 브라우저에서 같은 호출을 찾을 수 있게 서버가 발급한 ID만 응답한다. */
    static void setTraceHeader(String id) {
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
