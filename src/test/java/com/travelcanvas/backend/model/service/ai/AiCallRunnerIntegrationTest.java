package com.travelcanvas.backend.model.service.ai;

import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import com.travelcanvas.backend.model.service.tracing.AiTracing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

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
    @Autowired private AiBudgetLedger ledger;
    @Autowired private TransactionTemplate transactions;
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

    @Test
    void separateRunnersCompeteForOneRemainingReservation() throws Exception {
        var cli = new AiCallRunner(ledger, AiProvider.OPENAI, new BigDecimal("0.003"));
        var first = tracing.start("service");
        var second = tracing.start("cli", AiTracing.Source.TEAM_SYNTHETIC, "A1", "test-run");
        var service = request(901, "INTERPRET");
        var evaluation = request(0, "PLAN_A1");
        var ready = new CyclicBarrier(2);
        // 둘 중 먼저 끝나는 호출도 예약액 전부를 사용하므로 하나만 승인되어야 한다.
        var full = new AiModel.Answer("{}", 522, 100);
        when(service.model().call(anyString(), anyString())).thenReturn(full);
        when(evaluation.model().call(anyString(), anyString())).thenReturn(full);
        try (first; second; var workers = Executors.newFixedThreadPool(2)) {
            var board = workers.submit(() -> {
                ready.await(10, SECONDS);
                return runner.run(first, service, json -> json);
            });
            var batch = workers.submit(() -> {
                ready.await(10, SECONDS);
                return cli.run(second, evaluation, json -> json);
            });
            assertThat(new String[]{board.get(10, SECONDS).reason(), batch.get(10, SECONDS).reason()})
                    .containsExactlyInAnyOrder(null, "BUDGET_BLOCKED");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE trace_id IN (?, ?)",
                    Long.class, first.traceId(), second.traceId())).isOne();
            assertThat(cli.remaining()).isEqualByComparingTo("0.000956");
        } finally {
            jdbc.update("DELETE FROM ai_call_log WHERE trace_id IN (?, ?)", first.traceId(), second.traceId());
        }
    }

    @Test
    void rollbackAfterATimeoutDoesNotReleaseTheUncertainReservation() {
        var failed = request(901, "INTERPRET");
        when(failed.model().call(anyString(), anyString())).thenThrow(new IllegalStateException("timeout"));
        var trace = tracing.start("plan");
        try (trace) {
            transactions.executeWithoutResult(status -> {
                assertThat(runner.run(trace, failed, json -> json).reason()).isEqualTo("MODEL_FAILED");
                status.setRollbackOnly();
            });
            assertThat(jdbc.queryForObject("""
                    SELECT est_cost_usd FROM ai_call_log WHERE trace_id = ? AND status = 'FAILED'
                    """, BigDecimal.class, trace.traceId())).isEqualByComparingTo("0.002044");
        } finally {
            jdbc.update("DELETE FROM ai_call_log WHERE trace_id = ?", trace.traceId());
        }
    }

    private AiCallRunner.Request request(long boardId, String purpose) {
        var model = mock(AiModel.class);
        when(model.name()).thenReturn("test-model");
        return new AiCallRunner.Request(boardId, purpose, model, "test.md", "a".repeat(64),
                "system", "{}", 100, "{}");
    }
}
