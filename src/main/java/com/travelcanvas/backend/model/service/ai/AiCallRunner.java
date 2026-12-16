package com.travelcanvas.backend.model.service.ai;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.dao.AiCallMapper.Call;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Failure;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Trace;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

@Component
public final class AiCallRunner {
    private final AiCallMapper calls;
    private final BigDecimal limit;

    public AiCallRunner(AiCallMapper calls, @Value("${AI_BUDGET_USD:15}") BigDecimal limit) {
        this.calls = calls;
        this.limit = limit;
    }

    public record Request(long boardId, String purpose, AiModel model, String file, String hash,
                          String system, String schema, int maxOutput, String input) {
        @Override
        public String toString() {
            return "Request[purpose=" + purpose + ", file=" + file + "]";
        }
    }

    public record Result<T>(T value, String reason) {
    }

    /** 각 시도마다 비용을 예약하고 모델 응답과 검증 단계를 같은 트레이스에 남긴다. */
    public <T> Result<T> run(Trace trace, Request request, Function<String, T> validate) {
        var call = reserve(request, trace.traceId());
        if (call == null) {
            trace.fail(Failure.BUDGET_BLOCKED);
            return new Result<>(null, "BUDGET_BLOCKED");
        }
        long start = System.nanoTime();
        AiModel.Answer answer = null;
        String status = "FAILED";
        try {
            try (var generation = trace.generation(request.purpose(), request.model().name(),
                    request.file(), request.hash())) {
                try {
                    answer = request.model().call(request.system(), request.input());
                    generation.usage(answer.inputTokens(), answer.outputTokens());
                    generation.content(request.input(), answer.json());
                } catch (RuntimeException ex) {
                    // 공급자 오류에 카드 원문이 포함될 수 있어 예외 메시지를 기록하지 않는다.
                    generation.fail();
                    return new Result<>(null, "MODEL_FAILED");
                }
            }
            try (var step = trace.step("validate")) {
                try {
                    T value = validate.apply(answer.json());
                    status = "SUCCESS";
                    return new Result<>(value, null);
                } catch (IllegalArgumentException | JacksonException ex) {
                    status = "INVALID_OUTPUT";
                    step.fail(Failure.INVALID_OUTPUT);
                    return new Result<>(null, status);
                }
            }
        } finally {
            int input = answer == null ? 0 : answer.inputTokens();
            int output = answer == null ? 0 : answer.outputTokens();
            // 시간 초과 등 사용량이 불명확하면 이미 과금됐을 수 있어 예약액을 유지한다.
            BigDecimal amount = input > 0 && output > 0 ? cost(input, output) : call.getCost();
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            calls.complete(call.getId(), input, output, amount, elapsed, status);
        }
    }

    /** 단일 서버에서 정리와 해석이 동시에 실행될 때도 진행 중인 예약액까지 합산한다. */
    private synchronized Call reserve(Request request, String traceId) {
        BigDecimal reserved = BigDecimal.ZERO;
        String model = request.model().name();
        if (!"stub".equals(model)) {
            int bytes = (request.system() + request.schema() + request.input()).getBytes(StandardCharsets.UTF_8).length;
            reserved = cost(bytes + 512, request.maxOutput());
            if (calls.totalCost().add(reserved).compareTo(limit) > 0) {
                return null;
            }
        }
        var call = new Call(request.boardId(), request.purpose(), model, request.file(), request.hash(),
                reserved, traceId);
        calls.reserve(call);
        return call;
    }

    private BigDecimal cost(int input, int output) {
        return BigDecimal.valueOf(2L * input + 10L * output, 6);
    }
}
