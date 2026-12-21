package com.travelcanvas.backend.model.service.ai;

import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import com.travelcanvas.backend.model.service.tracing.AiTracing;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {"AI_PAID_CALLS_ENABLED=false", "AI_PROVIDER=OPENAI", "AI_BUDGET_USD=0.003"})
@ActiveProfiles({"local", "test-db"})
class AiCallRunnerIntegrationTest {
    @Autowired private AiCallRunner runner;
    @Autowired private AiTracing tracing;
    @Autowired private JdbcTemplate jdbc;

    @ParameterizedTest
    @CsvSource({"ARRANGE, INTERPRET", "INTERPRET, ARRANGE"})
    void pendingReservationBlocksAnotherPurposeOnADifferentBoard(String first, String second) throws Exception {
        var pending = request(901, first);
        var competing = request(902, second);
        var modelStarted = new CountDownLatch(1);
        var releaseModel = new CountDownLatch(1);
        when(pending.model().call(anyString(), anyString())).thenAnswer(invocation -> {
            modelStarted.countDown();
            assertThat(releaseModel.await(30, SECONDS)).as("다른 용도의 예산 확인 대기").isTrue();
            return new AiModel.Answer("{}", 10, 2);
        });

        var firstTrace = tracing.start(first);
        var secondTrace = tracing.start(second);
        try (firstTrace; secondTrace; var workers = Executors.newFixedThreadPool(2)) {
            var accepted = workers.submit(() -> runner.run(firstTrace, pending, json -> json));
            try {
                assertThat(modelStarted.await(10, SECONDS)).as("첫 모델 호출 대기").isTrue();
                // 각 요청의 예약액은 상한 이내지만 두 요청을 합치면 상한을 넘는다.
                assertThat(jdbc.queryForObject("""
                        SELECT est_cost_usd FROM ai_call_log WHERE trace_id = ? AND purpose = ? AND status = 'PENDING'
                        """, BigDecimal.class, firstTrace.traceId(), first)).isEqualByComparingTo("0.002044");
                var blocked = workers.submit(() -> runner.run(secondTrace, competing, json -> json));
                assertThat(blocked.get(10, SECONDS).reason()).isEqualTo("BUDGET_BLOCKED");
                verify(competing.model(), never()).call(anyString(), anyString());
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE trace_id = ?",
                        Long.class, secondTrace.traceId())).isZero();
            } finally {
                releaseModel.countDown();
            }
            assertThat(accepted.get(10, SECONDS).value()).isEqualTo("{}");
            assertThat(jdbc.queryForObject("""
                    SELECT est_cost_usd FROM ai_call_log WHERE trace_id = ? AND purpose = ? AND status = 'SUCCESS'
                    AND input_tokens = 10 AND output_tokens = 2
                    """, BigDecimal.class, firstTrace.traceId(), first)).isEqualByComparingTo("0.000040");
        } finally {
            jdbc.update("DELETE FROM ai_call_log WHERE trace_id IN (?, ?)",
                    firstTrace.traceId(), secondTrace.traceId());
        }
    }

    private AiCallRunner.Request request(long boardId, String purpose) {
        var model = mock(AiModel.class);
        when(model.name()).thenReturn("test-model");
        return new AiCallRunner.Request(boardId, purpose, model, "test.md", "a".repeat(64),
                "system", "{}", 100, "{}");
    }
}
