package com.travelcanvas.backend.model.service.arrange;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.dao.AiCallMapper.Call;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class ArrangementBudget {
    private final AiCallMapper calls;
    private final BigDecimal limit;

    ArrangementBudget(AiCallMapper calls, @Value("${AI_BUDGET_USD:15}") BigDecimal limit) {
        this.calls = calls;
        this.limit = limit;
    }

    /** 단일 서버에서 진행 중인 호출도 비용에 포함한다. 외부 응답을 기다리는 동안에는 잠그지 않는다. */
    synchronized Call reserve(long boardId, String model, ArrangementPrompt prompt, String input) {
        BigDecimal reserved = BigDecimal.ZERO;
        if (!"stub".equals(model)) {
            int bytes = (prompt.system + prompt.schema + input).getBytes(StandardCharsets.UTF_8).length;
            // UTF-8 바이트 수와 메시지 포장 여유분, 최대 출력 토큰으로 보수적으로 예약한다.
            reserved = cost(bytes + 512, OpenAiArrangementModel.MAX_OUTPUT);
            if (calls.totalCost().add(reserved).compareTo(limit) > 0) {
                return null;
            }
        }
        var call = new Call(boardId, model, ArrangementPrompt.FILE, prompt.hash, reserved,
                UUID.randomUUID().toString().replace("-", ""));
        calls.reserve(call);
        return call;
    }

    void complete(Call call, ArrangementModel.Answer answer, long elapsed, String status) {
        int input = answer == null ? 0 : answer.inputTokens();
        int output = answer == null ? 0 : answer.outputTokens();
        // 시간 초과 등으로 사용량을 모를 때는 이미 과금됐을 수 있어 예약액을 유지한다.
        BigDecimal amount = input > 0 && output > 0 ? cost(input, output) : call.getCost();
        calls.complete(call.getId(), input, output, amount, elapsed, status);
    }

    private BigDecimal cost(int input, int output) {
        return BigDecimal.valueOf(2L * input + 10L * output, 6);
    }
}
