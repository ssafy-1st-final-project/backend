package com.travelcanvas.backend.model.service.ai;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Function;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.dao.AiCallMapper.Call;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Failure;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Step;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Trace;
import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;

@RequiredArgsConstructor
public final class AiCallRunner {
    private final AiBudgetLedger ledger;
    private final AiProvider provider;
    private final BigDecimal limit;

    /** DB를 사용하지 않는 고정 응답 단위 테스트가 메모리 매퍼를 주입하는 경로다. */
    public AiCallRunner(AiCallMapper calls, AiProvider provider, BigDecimal limit) {
        this(new AiBudgetLedger(calls), provider, limit);
    }

    public AiProvider provider() {
        return provider;
    }

    public BigDecimal remaining() {
        return ledger.remaining(provider.name(), limit, true);
    }

    public record Request(long boardId, String purpose, AiModel model, String file, String hash,
                          String system, String schema, int maxOutput, String input,
                          String promptName, Integer promptVersion, String promptSource) {
        public Request(long boardId, String purpose, AiModel model, String file, String hash,
                       String system, String schema, int maxOutput, String input) {
            this(boardId, purpose, model, file, hash, system, schema, maxOutput, input, file, null, "BUILTIN");
        }

        @Override
        public String toString() {
            return "Request[purpose=" + purpose + ", file=" + file + "]";
        }
    }

    public record Result<T>(T value, String reason) {
    }

    /** 각 시도마다 비용을 예약하고 모델 응답과 검증 단계를 같은 트레이스에 남긴다. */
    public <T> Result<T> run(Trace trace, Request request, Function<String, T> validate) {
        return run(trace, request, (raw, step) -> validate.apply(raw));
    }

    /** 같은 호출의 검증 단계에만 폐기 사유와 건수를 기록한다. */
    public <T> Result<T> run(Trace trace, Request request, BiFunction<String, Step, T> validate) {
        return run(trace, request, false, validate);
    }

    /** 후속 결제가 있는 실모델 평가만 사용량 확인을 선행 조건으로 둔다. 고정 응답은 토큰이 0이다. */
    public <T> Result<T> run(Trace trace, Request request, boolean requireUsage,
                             BiFunction<String, Step, T> validate) {
        var model = request.model().name();
        var rate = provider.billingModel(model);
        var call = reserve(request, trace, model, rate);
        if (call == null) {
            trace.fail(Failure.BUDGET_BLOCKED);
            return new Result<>(null, "BUDGET_BLOCKED");
        }
        long start = System.nanoTime();
        AiModel.Answer answer = null;
        String status = "FAILED";
        try {
            try (var generation = trace.generation(request.purpose(), model,
                    request.file(), request.hash())) {
                generation.prompt(request.promptName(), request.promptVersion(), request.promptSource());
                try {
                    answer = request.model().call(request.system(), request.input());
                    generation.usage(answer.inputTokens(), answer.outputTokens());
                    generation.content(request.input(), answer.json());
                    // 평가에서 사용량이 누락되면 예약액을 보전하고 다음 유료 단계로 넘어가지 않는다.
                    if (requireUsage && (answer.inputTokens() <= 0 || answer.outputTokens() <= 0)) {
                        generation.fail();
                        return new Result<>(null, "UNKNOWN_USAGE");
                    }
                } catch (RuntimeException ex) {
                    // 공급자 오류에 카드 원문이 포함될 수 있어 예외 메시지를 기록하지 않는다.
                    generation.fail();
                    return new Result<>(null, "MODEL_FAILED");
                }
            }
            try (var step = trace.step("validate")) {
                try {
                    T value = validate.apply(answer.json(), step);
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
            BigDecimal amount = input > 0 && output > 0 ? rate.cost(input, output) : call.getCost();
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            ledger.complete(call.getId(), input, output, amount, elapsed, status);
        }
    }

    /** 입력 바이트와 최대 출력으로 먼저 예약하고 사용량을 확인한 뒤 실제 추정액으로 바꾼다. */
    private Call reserve(Request request, Trace trace, String model, AiProvider.Model rate) {
        int bytes = (request.system() + request.schema() + request.input()).getBytes(StandardCharsets.UTF_8).length;
        BigDecimal reserved = rate.cost(bytes + 512, request.maxOutput());
        var call = new Call(request.boardId(), request.purpose(), provider.name(), model,
                request.file(), request.hash(),
                reserved, trace.traceId());
        call.setRunId(trace.runId());
        call.setPromptName(request.promptName());
        call.setPromptVersion(request.promptVersion());
        call.setPromptSource(request.promptSource());
        return ledger.reserve(call, limit) ? call : null;
    }
}
