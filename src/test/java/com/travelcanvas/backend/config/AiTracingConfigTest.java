package com.travelcanvas.backend.config;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class AiTracingConfigTest {
    @Test
    void issuesLocalTraceIdsWithoutAnExporterWhenKeysAreMissingOrTestsAreRunning() {
        var config = new AiTracingConfig() {
            @Override
            AiTracing exporting(String base, String publicKey, String secretKey) {
                throw new AssertionError("Unexpected exporter");
            }
        };
        var env = new MockEnvironment();
        try (var tracing = config.aiTracing(env); var trace = tracing.start("plan")) {
            assertThat(trace.traceId()).matches("[0-9a-f]{32}").isNotEqualTo("0".repeat(32));
        }
        env.setProperty("LANGFUSE_PUBLIC_KEY", "demo");
        config.aiTracing(env).close();
        env.setProperty("LANGFUSE_SECRET_KEY", "demo");
        env.setProperty("LANGFUSE_BASE_URL", "https://cloud.langfuse.com.invalid");
        config.aiTracing(env).close();
        env.setProperty("LANGFUSE_BASE_URL", "https://cloud.langfuse.com");
        env.setActiveProfiles("test-db");
        config.aiTracing(env).close();
    }

    @Test
    void exportsOtlpWithAuthenticationAndSurvivesReceiverFailure() throws Exception {
        var receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var auth = new AtomicReference<String>();
        var payload = new AtomicReference<String>();
        receiver.createContext("/api/public/otel/v1/traces", exchange -> {
            try (exchange) {
                auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                payload.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
                exchange.sendResponseHeaders(401, -1);
            }
        });
        receiver.start();
        try {
            String base = "http://127.0.0.1:" + receiver.getAddress().getPort();
            try (var tracing = new AiTracingConfig().exporting(base, "demo", "demo");
                 var trace = tracing.start("plan");
                 var generation = trace.generation("interpret", "stub", "interpret.txt", "abc")) {
                generation.content("private input", "private output");
            }
            var expected = Base64.getEncoder().encodeToString("demo:demo".getBytes(StandardCharsets.UTF_8));
            assertThat(auth.get()).isEqualTo("Basic " + expected);
            assertThat(payload.get()).contains("interpret.txt").doesNotContain(expected, "private");
        } finally {
            receiver.stop(0);
        }
    }
}
