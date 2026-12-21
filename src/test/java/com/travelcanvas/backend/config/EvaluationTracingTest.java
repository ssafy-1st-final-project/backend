package com.travelcanvas.backend.config;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class EvaluationTracingTest {
    @Test
    void readsLocalSettingsOnlyAsFallback(@TempDir Path root) throws Exception {
        var file = Files.writeString(root.resolve(".env"), "LANGFUSE_SECRET_KEY='sample'\nLANGFUSE_PUBLIC_KEY=old");
        var env = Map.of("LANGFUSE_PUBLIC_KEY", "new");
        var settings = new AiTracingConfig.Settings(EvaluationTracing.settings(file, env::get));
        assertThat(settings.publicKey).isEqualTo("new");
        assertThat(settings.secretKey).isEqualTo("sample");
        assertThat(settings.enabled()).isTrue();
    }

    @Test
    void disabledRunsStillIssueTraceIds() {
        try (var evaluation = EvaluationTracing.open(false); var trace = evaluation.tracing().start("plan")) {
            assertThat(trace.traceId()).matches("[0-9a-f]{32}");
            evaluation.score(trace.traceId(), "feasible", 1);
        }
    }

    @Test
    void linksNumericScoresToTheExportedTraceAndContinuesAfterFailure() throws Exception {
        var receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var traceBytes = new AtomicReference<byte[]>();
        var attempts = new AtomicInteger();
        var auth = new AtomicReference<String>();
        var payload = new AtomicReference<String>();
        receiver.createContext("/api/public/otel/v1/traces", exchange -> {
            try (exchange) {
                traceBytes.set(exchange.getRequestBody().readAllBytes());
                exchange.sendResponseHeaders(200, -1);
            }
        });
        receiver.createContext("/api/public/scores", exchange -> {
            try (exchange) {
                auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                payload.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                int attempt = attempts.incrementAndGet();
                String result = attempt == 1 ? "{\"message\":\"access denied\"}" : "{\"id\":\"sample\"}";
                byte[] body = result.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(attempt == 1 ? 401 : 200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        receiver.start();
        try {
            String base = "http://127.0.0.1:" + receiver.getAddress().getPort();
            // 환경 변수로는 로컬 모의 서버 등 허용 목록 밖의 주소를 활성화할 수 없다.
            var settings = Map.of("LANGFUSE_BASE_URL", base,
                    "LANGFUSE_PUBLIC_KEY", "demo", "LANGFUSE_SECRET_KEY", "demo");
            try (var local = EvaluationTracing.open(settings::get); var trace = local.tracing().start("plan")) {
                local.score(trace.traceId(), "feasible", 1);
            }
            assertThat(attempts.get()).isZero();
            assertThat(traceBytes.get()).isNull();

            String traceId;
            try (var evaluation = EvaluationTracing.exporting(base, "demo", "demo")) {
                try (var trace = evaluation.tracing().start("plan", Source.TEAM_SYNTHETIC, "A2", "sample")) {
                    traceId = trace.traceId();
                }
                evaluation.score(traceId, "feasible", 1);
                evaluation.score(traceId, "preference", Double.NaN);
                evaluation.score(traceId, "preference", 1.1);
                evaluation.score(traceId, "preference", 0.75);
            }

            assertThat(HexFormat.of().formatHex(traceBytes.get())).contains(traceId);
            assertThat(attempts.get()).isEqualTo(2);
            assertThat(auth.get()).isEqualTo("Basic "
                    + Base64.getEncoder().encodeToString("demo:demo".getBytes(StandardCharsets.UTF_8)));
            var score = JsonMapper.builder().build().readTree(payload.get());
            assertThat(score.path("traceId").asString()).isEqualTo(traceId);
            assertThat(score.path("name").asString()).isEqualTo("preference");
            assertThat(score.path("dataType").asString()).isEqualTo("NUMERIC");
            assertThat(score.path("value").asDouble()).isEqualTo(0.75);
        } finally {
            receiver.stop(0);
        }
    }
}
