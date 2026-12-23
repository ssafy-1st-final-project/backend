package com.travelcanvas.backend.model.service.ai;

import java.math.BigDecimal;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {"AI_PROVIDER=GMS", "AI_BUDGET_USD=0", "GMS_BUDGET_CREDITS=1.042"})
@ActiveProfiles({"local", "test-db"})
@Transactional
class GmsBudgetIntegrationTest {
    @Autowired private AiCallRunner runner;
    @Autowired private AiCallMapper calls;
    @Autowired private AiTracing tracing;
    @Autowired private JdbcTemplate jdbc;

    @AfterTransaction
    void removeCommittedCosts() {
        jdbc.update("DELETE FROM ai_call_log WHERE board_id = 901 AND provider = 'GMS' AND prompt_file = 'test.txt'");
    }

    @Test
    void creditsExcludeLegacyDollarsAndRetainReservationsWhenUsageIsUnknown() {
        jdbc.update("""
                INSERT INTO ai_call_log (purpose, model, prompt_file, prompt_hash, input_tokens, output_tokens,
                                         est_cost_usd, latency_ms, status)
                VALUES ('ARRANGE', 'old', 'old.txt', 'abc', 1, 1, 15, 0, 'SUCCESS')
                """);
        var dollars = calls.totalCost("OPENAI");
        assertThat(dollars).isGreaterThanOrEqualTo(new BigDecimal("15"));
        var model = mock(AiModel.class);
        when(model.name()).thenReturn(AiProvider.GMS.getModel());
        when(model.call("system", "{}")).thenAnswer(invocation -> {
            // 522개 입력, 최대 100개 출력의 예약액. 이전 달러 지출과 무관하게 승인된다.
            assertThat(calls.totalCost("GMS")).isEqualByComparingTo("1.022");
            return new AiModel.Answer("{}", 10, 2);
        }).thenThrow(new IllegalStateException("timeout"));
        var request = new AiCallRunner.Request(901, "ARRANGE", model, "test.txt", "abc", "system", "{}", 100, "{}");
        try (var trace = tracing.start("arrange")) {
            assertThat(runner.run(trace, request, json -> json).value()).isEqualTo("{}");
            assertThat(calls.totalCost("GMS")).isEqualByComparingTo("0.020");
            assertThat(runner.run(trace, request, json -> json).reason()).isEqualTo("MODEL_FAILED");
            assertThat(calls.totalCost("GMS")).isEqualByComparingTo("1.042");
            assertThat(runner.run(trace, request, json -> json).reason()).isEqualTo("BUDGET_BLOCKED");
            verify(model, times(2)).call("system", "{}");
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM ai_call_log WHERE trace_id = ? AND provider = 'GMS'
                    AND model = 'gpt-6-luna' AND est_cost_usd = 0
                    """, Long.class, trace.traceId())).isEqualTo(2L);
        }
        assertThat(calls.totalCost("OPENAI")).isEqualByComparingTo(dollars);
    }
}
