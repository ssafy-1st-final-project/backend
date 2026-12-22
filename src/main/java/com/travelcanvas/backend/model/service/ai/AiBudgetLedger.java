package com.travelcanvas.backend.model.service.ai;

import java.math.BigDecimal;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.dao.AiCallMapper.Call;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
public class AiBudgetLedger {
    private static final BigDecimal PROJECT_USD = new BigDecimal("100");
    private static final BigDecimal EVALUATION_USD = new BigDecimal("40");
    private final AiCallMapper calls;

    /** 평가 장부에는 기존 파일럿의 예약액과 실제 과금도 포함한다. */
    public BigDecimal remaining(String provider, BigDecimal limit, boolean evaluation) {
        var spent = calls.totalCost(provider);
        if (!AiProvider.OPENAI.name().equals(provider)) {
            return limit.subtract(spent);
        }
        var remaining = limit.min(PROJECT_USD).subtract(spent);
        return evaluation ? remaining.min(EVALUATION_USD.subtract(calls.openAiEvaluationCost())) : remaining;
    }

    /** 서버와 CLI가 같은 DB를 쓸 때도 상한 확인과 예약을 직렬화한다. 모델을 기다리기 전에 커밋한다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public boolean reserve(Call call, BigDecimal limit) {
        // 공급자별 고정 행이 누락되면 MyBatis가 기본형 반환값을 채울 수 없어 호출 전에 중단된다.
        calls.lockProvider(call.getProvider());
        if (remaining(call.getProvider(), limit, call.getRunId() != null).compareTo(call.getCost()) < 0) {
            return false;
        }
        calls.reserve(call);
        return true;
    }

    /** 외부 호출 후 서비스 저장에 실패하거나 기존 트랜잭션이 롤백돼도 비용 기록을 유지한다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void complete(long id, int input, int output, BigDecimal amount, long elapsed, String status) {
        calls.complete(id, input, output, amount, elapsed, status);
    }
}
