package com.travelcanvas.backend.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.function.Function;

import com.langfuse.client.LangfuseClient;
import com.langfuse.client.resources.commons.types.CreateScoreValue;
import com.langfuse.client.resources.commons.types.ScoreDataType;
import com.langfuse.client.resources.score.types.CreateScoreRequest;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import io.opentelemetry.api.trace.TraceId;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class EvaluationTracing implements AutoCloseable {
    private final AiTracing tracing;
    private final LangfuseClient client;

    /** 명시적으로 켰을 때만 서버와 같은 .env를 읽는다. 환경 변수가 파일보다 우선한다. */
    public static EvaluationTracing open(boolean enabled) {
        if (!enabled) {
            return new EvaluationTracing(AiTracing.local(), null);
        }
        try {
            return open(settings(Path.of(".env"), System::getenv));
        } catch (IOException | RuntimeException ex) {
            log.warn("Langfuse를 초기화할 수 없어 평가 결과를 로컬에만 기록합니다.");
            return new EvaluationTracing(AiTracing.local(), null);
        }
    }

    static Function<String, String> settings(Path file, Function<String, String> env) throws IOException {
        var properties = new Properties();
        if (Files.isRegularFile(file)) {
            try (var reader = Files.newBufferedReader(file)) {
                properties.load(reader);
            }
        }
        return key -> {
            var value = env.apply(key);
            return value == null ? properties.getProperty(key) : value;
        };
    }

    static EvaluationTracing open(Function<String, String> read) {
        var settings = new AiTracingConfig.Settings(read);
        if (settings.enabled()) {
            return exporting(settings.base, settings.publicKey, settings.secretKey);
        }
        log.warn("Langfuse 설정을 확인하세요. 평가 결과를 로컬에만 기록합니다.");
        return new EvaluationTracing(AiTracing.local(), null);
    }

    static EvaluationTracing exporting(String base, String publicKey, String secretKey) {
        var client = LangfuseClient.builder().url(base).credentials(publicKey, secretKey)
                .timeout(3).maxRetries(0).build();
        return new EvaluationTracing(new AiTracingConfig().exporting(base, publicKey, secretKey), client);
    }

    public AiTracing tracing() {
        return tracing;
    }

    /** 결과 파일 저장 후 트레이스에 수치만 연결한다. 응답 본문과 예외 메시지는 출력하지 않는다. */
    public void score(String traceId, String name, double value) {
        if (client == null) {
            return;
        }
        if (!TraceId.isValid(traceId) || name == null || name.isBlank()
                || !Double.isFinite(value) || value < 0 || value > 1) {
            log.warn("트레이스 ID, 이름 또는 값이 잘못된 평가 점수를 건너뜁니다.");
            return;
        }
        try {
            client.score().create(CreateScoreRequest.builder().name(name).value(CreateScoreValue.of(value))
                    .traceId(traceId).dataType(ScoreDataType.NUMERIC).build());
        } catch (RuntimeException failure) {
            log.warn("Langfuse 점수 전송에 실패했습니다. 평가 결과 CSV를 확인하세요.");
        }
    }

    @Override
    public void close() {
        tracing.close();
    }
}
