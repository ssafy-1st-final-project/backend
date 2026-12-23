package com.travelcanvas.backend.controller;

import java.util.List;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.config.InMemoryTracingConfig;
import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.service.ai.AiModel.Answer;
import com.travelcanvas.backend.model.service.arrange.ArrangementModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static io.opentelemetry.api.common.AttributeKey.stringKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"AI_PAID_CALLS_ENABLED=false", "AI_PROVIDER=OPENAI", "AI_BUDGET_USD=1"})
@AutoConfigureMockMvc
@Import(InMemoryTracingConfig.class)
@ActiveProfiles({"local", "test-db"})
@Transactional
class ConstraintIntegrationTest {
    private static final String SELECT = "/api/v1/boards/811/candidate-sets";
    private static final String INTERPRET = "/api/v1/candidate-sets/{setId}/constraints";
    private static final String EDIT = "/api/v1/constraints/{id}";
    private static final String SET_CONDITION = "/api/v1/candidate-sets/{setId}/candidates/{cardId}/conditions/{type}";
    private static final String CARDS = "{\"cardIds\":[841,842]}";
    private static final String EVENING = """
            {"cardId":841,"type":"TIME_WINDOW","params":{"start":"17:00","end":"21:00"},"sourceSpan":"저녁에"}
            """;
    private static final String MEAL = """
            {"cardId":841,"type":"MEAL_SLOT","params":{"slot":"%s"},"sourceSpan":"%s"}
            """;
    private static final String TWO_HOURS = """
            {"cardId":842,"type":"DURATION","params":{"minutes":120},"sourceSpan":"2시간"}
            """;
    private static final String HUNDRED_TWENTY_MINUTES = """
            {"cardId":842,"type":"DURATION","params":{"minutes":120},"sourceSpan":"120분"}
            """;
    private static final String DAY_ONE = """
            {"cardId":841,"type":"DAY_PIN","params":{"day":1},"sourceSpan":"1일차"}
            """;
    private static final String DAY_ELEVEN = """
            {"cardId":841,"type":"DAY_PIN","params":{"day":11},"sourceSpan":"11일차"}
            """;

    @Autowired private InMemorySpanExporter spans;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JsonMapper json;
    @MockitoBean private ConstraintModel model;
    @MockitoBean private ArrangementModel arrangement;
    private final MockHttpSession member = session(801);
    private final MockHttpSession outsider = session(802);

    @AfterTransaction
    void removeCommittedCosts() {
        jdbc.update("DELETE FROM ai_call_log WHERE board_id = 811 AND model = 'test-model'");
    }

    @BeforeEach
    void prepare() {
        spans.reset();
        doReturn("test-model").when(model).name();
        doReturn("test-model").when(arrangement).name();
        jdbc.update("""
                INSERT INTO user_account (user_id, provider, provider_user_id, nickname, onboarded)
                VALUES (801, 'KAKAO', '81001', '여행자', TRUE), (802, 'KAKAO', '81002', '다른 여행자', TRUE)
                """);
        jdbc.update("""
                INSERT INTO board (board_id, title, start_date, end_date, day_start, day_end, invite_token)
                VALUES (811, '제주', '2026-12-20', '2026-12-21', '09:00', '21:00', 'candidate-board'),
                       (812, '다른 여행', '2026-12-22', '2026-12-23', '09:00', '21:00', 'candidate-other')
                """);
        jdbc.update("""
                INSERT INTO member (member_id, board_id, user_id, alias)
                VALUES (821, 811, 801, 'M1'), (822, 812, 802, 'M1')
                """);
        jdbc.update("""
                INSERT INTO place (place_id, external_id, name, lat, lng)
                VALUES (831, 'constraint-market', '기념품 시장', 33, 126),
                       (832, 'constraint-restaurant', '성산 식당', 33.45, 126.91)
                """);
        jdbc.update("""
                INSERT INTO card (card_id, board_id, author_member_id, category, name_desc,
                                  place_id, pos_x, pos_y, deactivated_at)
                VALUES (841, 811, 821, '음식·카페', '성산 흑돼지, 저녁에', 832, 1, 2, NULL),
                       (842, 811, 821, '쇼핑', NULL, 831, 3, 4, NULL),
                       (843, 811, 821, '숙소', NULL, NULL, 5, 6, NULL),
                       (844, 811, 821, '기타', NULL, NULL, 7, 8, CURRENT_TIMESTAMP),
                       (845, 812, 822, '체험', NULL, NULL, 9, 10, NULL)
                """);
    }

    @Test
    void rejectsNonNumericCandidateSetIdBeforeInterpretation() throws Exception {
        submit(member, post(INTERPRET, "invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("X-Trace-Id"))
                .andExpect(jsonPath("$.code").value("ERR_VALIDATION"));
    }

    @Test
    void browserCanMatchInterpretationToTheLedgerAndFollowingPlanWithoutChoosingTheTrace() throws Exception {
        jdbc.update("UPDATE board SET lodging_place_id = 832 WHERE board_id = 811");
        respond(EVENING);
        var selected = submit(member, post(SELECT).content("{\"cardIds\":[841]}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long setId = json.readTree(selected.getContentAsByteArray()).path("candidateSetId").asLong();
        String supplied = "a".repeat(32);
        String traceId = submit(member, post(INTERPRET, setId).header("X-Trace-Id", supplied))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("X-Trace-Id");
        assertPlan(traceId, StatusCode.UNSET, "AI");
        assertThat(traceId).matches("[0-9a-f]{32}").isNotEqualTo(supplied);
        assertThat(jdbc.queryForObject("SELECT trace_id FROM ai_call_log WHERE trace_id = ?", String.class, traceId))
                .isEqualTo(traceId);
        submit(member, post("/api/v1/candidate-sets/{setId}/itineraries", setId).header("X-Trace-Id", supplied))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Trace-Id", traceId));
    }

    @Test
    void previewsThenInterpretsOnlySelectedCardsAndPersistsUserChanges() throws Exception {
        jdbc.update("UPDATE card SET place_id = NULL WHERE card_id = 841");
        doReturn(answer("""
                {"assignments":[{"cardId":841,"axis":"REGION","key":"동부","sourceSpan":"성산"}]}
                """)).when(arrangement).call(anyString(), anyString());
        respond(EVENING);
        submit(member, post("/api/v1/boards/811/arrangements").content("{\"axis\":\"REGION\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("AI"))
                .andExpect(jsonPath("$.status").value("PREVIEW"))
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].cardId").value(841))
                .andExpect(jsonPath("$.items[0].region.sourceSpan").value("성산"));
        jdbc.update("UPDATE card SET place_id = 832 WHERE card_id = 841");
        long setId = select();
        long revision = revision(setId);
        submit(member, post(INTERPRET, setId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.candidateSetId").value(setId))
                .andExpect(jsonPath("$.missingLocationCardIds").isEmpty())
                .andExpect(jsonPath("$.mode").value("AI"))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].cardId", contains(841)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].sourceSpan", contains("저녁에")))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].params.start", contains("17:00")))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].params.end", contains("21:00")))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].origin", contains("CATEGORY_RULE")))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].params.minutes", contains(45)));
        assertThat(revision(setId)).isEqualTo(revision + 1);
        assertThat(jdbc.queryForList("""
                SELECT DISTINCT card_id FROM constraint_item WHERE candidate_set_id = ? ORDER BY card_id
                """, Long.class, setId)).containsExactly(841L, 842L);
        assertThat(jdbc.queryForList("""
                SELECT purpose FROM ai_call_log WHERE board_id = 811 AND model = 'test-model' AND status = 'SUCCESS'
                AND input_tokens = 100 AND output_tokens = 50 AND est_cost_usd = 0.000700
                AND LENGTH(prompt_hash) = 64 AND LENGTH(trace_id) = 32 ORDER BY call_id
                """, String.class)).containsExactly("ARRANGE", "INTERPRET");

        long id = constraintId(setId, "TIME_WINDOW");
        submit(member, patch(EDIT, id).content("""
                {"enabled":true,"params":{"start":"18:00","end":"20:00"}}
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.constraintId").value(id))
                .andExpect(jsonPath("$.sourceSpan").value("저녁에"))
                .andExpect(jsonPath("$.origin").value("USER"));
        submit(member, patch(EDIT, id).content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.params.start").value("18:00"))
                .andExpect(jsonPath("$.params.end").value("20:00"));
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM constraint_item WHERE constraint_id = ? AND origin = 'USER' AND enabled = FALSE
                """, Long.class, id)).isOne();
        assertThat(revision(setId)).isEqualTo(revision + 3);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM candidate_set s JOIN ai_call_log l ON l.trace_id = s.trace_id
                WHERE s.candidate_set_id = ? AND LENGTH(s.span_id) = 16 AND l.purpose = 'INTERPRET'
                """, Long.class, setId)).isOne();
    }

    @Test
    void sendsAndValidatesOnlyLocatedCandidatesButKeepsUserEditsOnAllCards() throws Exception {
        jdbc.update("UPDATE card SET place_id = NULL, name_desc = '성산일출봉 산책' WHERE card_id = 842");
        long setId = selectWithMissingLocations(842);
        // 원문에 있는 구절이라도 모델에 전달하지 않은 카드의 제안은 저장하지 않는다.
        respond(EVENING, """
                {"cardId":842,"type":"MUST_VISIT","params":{},"sourceSpan":"성산일출봉 산책"}
                """);
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("AI"))
                .andExpect(jsonPath("$.missingLocationCardIds", contains(842)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].cardId", contains(841)))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].origin", contains("CATEGORY_RULE")))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].params.minutes", contains(45)));
        var payload = ArgumentCaptor.forClass(String.class);
        verify(model).call(anyString(), payload.capture());
        var cards = json.readTree(payload.getValue());
        assertThat(cards.size()).isOne();
        assertThat(cards.get(0).path("cardId").asLong()).isEqualTo(841);
        assertThat(payload.getValue()).doesNotContain("성산일출봉 산책");

        long id = durationId(setId);
        submit(member, patch(EDIT, id).content("{\"params\":{\"minutes\":75}}")).andExpect(status().isOk());
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].origin", contains("USER")))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].params.minutes", contains(75)));
        assertThat(durationId(setId)).isEqualTo(id);
    }

    @Test
    void skipsModelAndCostReservationWhenOnlyAnUnlocatedCardHasText() throws Exception {
        jdbc.update("UPDATE card SET place_id = NULL WHERE card_id = 841");
        long setId = selectWithMissingLocations(841);
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("RULE_ONLY"))
                .andExpect(jsonPath("$.reason").value("NO_TEXT"))
                .andExpect(jsonPath("$.missingLocationCardIds", contains(841)))
                .andExpect(jsonPath("$.constraints[*].origin", contains("CATEGORY_RULE", "CATEGORY_RULE")))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 841)].params.minutes", contains(60)))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].params.minutes", contains(45)));
        verify(model, never()).call(anyString(), anyString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE board_id = 811", Long.class)).isZero();
    }

    @Test
    void rejectsEmptyDuplicateLodgingInactiveAndForeignCardsWithoutPartialSelection() throws Exception {
        for (String ids : List.of("[]", "[841,841]", "[841,843]", "[841,844]", "[841,845]")) {
            submit(member, post(SELECT).content("{\"cardIds\":" + ids + "}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ERR_INVALID_CANDIDATE"));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM candidate_set WHERE board_id = 811", Long.class))
                .isZero();
    }

    @Test
    void requiresMembershipAtEveryStepAndCsrfBeforeCallingModel() throws Exception {
        respond(EVENING);
        submit(new MockHttpSession(), post(SELECT).content(CARDS)).andExpect(status().isUnauthorized());
        submit(outsider, post(SELECT).content(CARDS)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_BOARD_FORBIDDEN"));
        long setId = select();
        mvc.perform(post(INTERPRET, setId).session(member)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_CSRF_INVALID"));
        submit(outsider, post(INTERPRET, setId)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_BOARD_FORBIDDEN"));
        submit(member, post(INTERPRET, Long.MAX_VALUE)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_NOT_FOUND"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE board_id = 811", Long.class)).isZero();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long id = constraintId(setId, "TIME_WINDOW");
        submit(outsider, patch(EDIT, id).content("{\"enabled\":false}")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_BOARD_FORBIDDEN"));
        submit(member, patch(EDIT, Long.MAX_VALUE).content("{\"enabled\":false}")).andExpect(status().isNotFound());
    }

    @Test
    void rejectsInvalidChangesWithoutOverwritingEvidenceOrAdvancingRevision() throws Exception {
        respond(EVENING);
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long id = constraintId(setId, "TIME_WINDOW");
        long revision = revision(setId);
        for (String body : List.of("{}", "{\"params\":{\"day\":2}}",
                "{\"params\":{\"start\":\"19:00\",\"end\":\"17:00\"}}",
                "{\"params\":{\"start\":\"17:00\",\"end\":\"25:00\"}}")) {
            submit(member, patch(EDIT, id).content(body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ERR_VALIDATION"));
        }
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM constraint_item WHERE constraint_id = ? AND origin = 'LLM'
                AND enabled = TRUE AND source_span = '저녁에'
                """, Long.class, id)).isOne();
        assertThat(revision(setId)).isEqualTo(revision);
    }

    @Test
    void validatesUserDayAgainstTripLengthAndKeepsUnsupportedDisabled() throws Exception {
        respond("""
                {"cardId":841,"type":"DAY_PIN","params":{"day":-1},"sourceSpan":"마지막 날"},
                {"cardId":842,"type":"UNSUPPORTED","params":{},"sourceSpan":"분위기 좋을 때"}
                """);
        jdbc.update("UPDATE card SET name_desc = '마지막 날' WHERE card_id = 841");
        jdbc.update("UPDATE card SET name_desc = '분위기 좋을 때' WHERE card_id = 842");
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')].params.day", contains(2)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'UNSUPPORTED')].enabled", contains(false)));
        long day = constraintId(setId, "DAY_PIN");
        submit(member, patch(EDIT, day).content("{\"params\":{\"day\":3}}")).andExpect(status().isBadRequest());
        submit(member, patch(EDIT, day).content("{\"params\":{\"day\":1}}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.params.day").value(1))
                .andExpect(jsonPath("$.origin").value("USER"));
        submit(member, patch(EDIT, constraintId(setId, "UNSUPPORTED")).content("{\"enabled\":true}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void discardsInterpretationWhenRevisionChangesDuringTheModelCall() throws Exception {
        long setId = select();
        doAnswer(invocation -> {
            // 응답을 기다리는 사이 다른 멤버가 조건을 변경한 상황을 재현한다.
            jdbc.update("UPDATE candidate_set SET revision = revision + 1 WHERE candidate_set_id = ?", setId);
            return constraints(EVENING);
        }).when(model).call(anyString(), anyString());
        var traceId = submit(member, post(INTERPRET, setId)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERR_CANDIDATE_SET_STALE"))
                .andReturn().getResponse().getHeader("X-Trace-Id");
        assertPlan(traceId, StatusCode.ERROR, "CANDIDATE_SET_STALE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM constraint_item WHERE candidate_set_id = ?",
                Long.class, setId)).isZero();
    }

    @Test
    void refusesToStoreConditionsWhenAccountIsWithdrawnDuringTheModelCall() throws Exception {
        long setId = select();
        doAnswer(invocation -> {
            // 탈퇴한 계정의 작성자 표시를 위해 멤버 행은 보존된다.
            jdbc.update("UPDATE user_account SET deleted_at = CURRENT_TIMESTAMP WHERE user_id = 801");
            return constraints(EVENING);
        }).when(model).call(anyString(), anyString());
        var traceId = submit(member, post(INTERPRET, setId)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_BOARD_FORBIDDEN"))
                .andReturn().getResponse().getHeader("X-Trace-Id");
        assertPlan(traceId, StatusCode.ERROR, "BOARD_FORBIDDEN");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM constraint_item WHERE candidate_set_id = ?",
                Long.class, setId)).isZero();
    }

    @Test
    void returnsSnapshotsInRequestOrderAndInterpretsThemAfterSourceDeletion() throws Exception {
        var response = submit(member, post(SELECT).content("{\"cardIds\":[842,841]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cardIds", contains(842, 841)))
                .andExpect(jsonPath("$.candidates[*].cardId", contains(842, 841)))
                .andExpect(jsonPath("$.candidates[0].category").value("쇼핑"))
                .andExpect(jsonPath("$.candidates[0].nameDesc").isEmpty())
                .andExpect(jsonPath("$.candidates[0].placeId").value(831))
                .andExpect(jsonPath("$.candidates[0].placeName").value("기념품 시장"))
                .andExpect(jsonPath("$.candidates[1].category").value("음식·카페"))
                .andExpect(jsonPath("$.candidates[1].nameDesc").value("성산 흑돼지, 저녁에"))
                .andExpect(jsonPath("$.candidates[1].placeId").value(832))
                .andExpect(jsonPath("$.candidates[1].placeName").value("성산 식당"))
                .andReturn().getResponse();
        long setId = json.readTree(response.getContentAsByteArray()).get("candidateSetId").asLong();
        submit(member, delete("/api/v1/cards/841")).andExpect(status().isNoContent());
        jdbc.update("UPDATE place SET name = '바뀐 장소명' WHERE place_id = 831");
        respond(EVENING);

        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("AI"))
                .andExpect(jsonPath("$.missingLocationCardIds").isEmpty())
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].sourceSpan", contains("저녁에")));
        var input = ArgumentCaptor.forClass(String.class);
        verify(model).call(anyString(), input.capture());
        assertThat(input.getValue()).contains("성산 흑돼지, 저녁에", "음식·카페", "기념품 시장").doesNotContain("바뀐 장소명");
    }

    @Test
    void preservesUserWindowAndDisabledDurationThroughRetriesAndBudgetBlock() throws Exception {
        respond(EVENING, """
                {"cardId":842,"type":"DURATION","params":{"minutes":90},"sourceSpan":"1시간 30분"}
                """);
        jdbc.update("UPDATE card SET name_desc = '시장 구경 1시간 30분' WHERE card_id = 842");
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long window = constraintId(setId, "TIME_WINDOW");
        long duration = durationId(setId);
        submit(member, patch(EDIT, window).content("""
                {"params":{"start":"18:00","end":"20:00"}}
                """)).andExpect(status().isOk());
        submit(member, patch(EDIT, duration).content("{\"enabled\":false}")).andExpect(status().isOk());

        assertEdits(setId, window, duration).andExpect(jsonPath("$.mode").value("AI"));
        doReturn(answer("{}")).when(model).call(anyString(), anyString());
        assertEdits(setId, window, duration).andExpect(jsonPath("$.reason").value("INVALID_OUTPUT"));
        // 누적 비용이 상한에 도달하면 다음 모델 호출을 예약하지 않는다.
        var ledger = new TransactionTemplate(transactionManager);
        ledger.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        ledger.executeWithoutResult(status ->
                jdbc.update("UPDATE ai_call_log SET est_cost_usd = 1 WHERE board_id = 811"));
        assertEdits(setId, window, duration).andExpect(jsonPath("$.mode").value("RULE_ONLY"))
                .andExpect(jsonPath("$.reason").value("BUDGET_BLOCKED"));
        verify(model, times(4)).call(anyString(), anyString());
        submit(member, patch(EDIT, window).content("{\"enabled\":false}")).andExpect(status().isOk());
    }

    private ResultActions assertEdits(long setId, long window, long duration) throws Exception {
        var result = submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints.length()").value(3))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].params.start", contains("18:00")))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].origin", contains("USER")))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].params.minutes", contains(90)))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].enabled", contains(false)));
        assertThat(jdbc.queryForList("""
                SELECT constraint_id FROM constraint_item
                WHERE candidate_set_id = ? AND origin = 'USER' AND retired_at IS NULL
                """, Long.class, setId)).containsExactlyInAnyOrder(window, duration);
        return result;
    }

    @Test
    void keepsAnEditWhenReinterpretationFindsAnIndependentWindow() throws Exception {
        jdbc.update("UPDATE card SET name_desc = '성산 흑돼지, 오전에 방문. 저녁에 방문.' WHERE card_id = 841");
        respond(EVENING);
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long id = constraintId(setId, "TIME_WINDOW");
        submit(member, patch(EDIT, id).content("{\"enabled\":false}")).andExpect(status().isOk());
        respond(EVENING, """
                {"cardId":841,"type":"TIME_WINDOW","params":{"start":"09:00","end":"12:00"},"sourceSpan":"오전에"}
                """);
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].sourceSpan",
                        contains("저녁에", "오전에")))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].enabled", contains(false, true)));
        submit(member, patch(EDIT, id).content("{\"enabled\":true}")).andExpect(status().isOk());
    }

    @Test
    void keepsOnlyUserConditionsWhenEverythingIsEditedAndTraceIsMissing() throws Exception {
        respond(EVENING, """
                {"cardId":841,"type":"DURATION","params":{"minutes":30},"sourceSpan":"30분"},
                {"cardId":842,"type":"DURATION","params":{"minutes":60},"sourceSpan":"1시간"}
                """);
        jdbc.update("UPDATE card SET name_desc = '저녁에 30분' WHERE card_id = 841");
        jdbc.update("UPDATE card SET name_desc = '시장 구경 1시간' WHERE card_id = 842");
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        jdbc.update("UPDATE candidate_set SET trace_id = NULL, span_id = NULL WHERE candidate_set_id = ?", setId);
        var ids = jdbc.queryForList("SELECT constraint_id FROM constraint_item WHERE candidate_set_id = ?",
                Long.class, setId);
        assertThat(ids).hasSize(3);
        for (long id : ids) {
            submit(member, patch(EDIT, id).content("{\"enabled\":false}")).andExpect(status().isOk());
        }
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[*].origin", contains("USER", "USER", "USER")))
                .andExpect(jsonPath("$.constraints[*].enabled", contains(false, false, false)));
    }

    @Test
    void movingAndEditingTheSourceOnlyChangesNewSelections() throws Exception {
        respond(EVENING);
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long id = constraintId(setId, "TIME_WINDOW");
        submit(member, patch("/api/v1/cards/841").content("{\"version\":0,\"posX\":42}"))
                .andExpect(status().isOk());
        submit(member, patch(EDIT, id).content("{\"enabled\":false}")).andExpect(status().isOk());
        long editedRevision = revision(setId);
        submit(member, patch("/api/v1/cards/841").content("{\"version\":1,\"nameDesc\":null}"))
                .andExpect(status().isOk());
        long newSet = select();
        assertThat(newSet).isNotEqualTo(setId);
        submit(member, post(INTERPRET, newSet)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("RULE_ONLY"))
                .andExpect(jsonPath("$.reason").value("NO_TEXT"))
                .andExpect(jsonPath("$.constraints[*].type", contains("DURATION", "DURATION")));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE board_id = 811", Long.class)).isOne();

        assertThat(revision(setId)).isEqualTo(editedRevision);
        submit(member, patch(EDIT, id).content("{\"enabled\":true}")).andExpect(status().isOk());
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("AI"))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].origin", contains("USER")))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].enabled", contains(true)));
        assertThat(constraintId(setId, "TIME_WINDOW")).isEqualTo(id);
    }

    @Test
    void retriesBadSchemaOnceAndFallsBackToCategoryRulesWithinOneTrace() throws Exception {
        doReturn(answer("{}")).when(model).call(anyString(), anyString());
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("RULE_ONLY"))
                .andExpect(jsonPath("$.reason").value("INVALID_OUTPUT"))
                .andExpect(jsonPath("$.constraints.length()").value(2))
                .andExpect(jsonPath("$.constraints[*].origin", contains("CATEGORY_RULE", "CATEGORY_RULE")));
        var traces = jdbc.queryForList("""
                SELECT trace_id FROM ai_call_log WHERE board_id = 811 AND purpose = 'INTERPRET'
                """, String.class);
        assertThat(traces).hasSize(2).doesNotContainNull().containsOnly(traces.getFirst());
        assertPlan(traces.getFirst(), StatusCode.UNSET, "INVALID_OUTPUT");
    }

    @Test
    void savesOnlyConditionsGroundedInTheirOwnCandidateText() throws Exception {
        jdbc.update("UPDATE card SET name_desc = '시장 구경' WHERE card_id = 842");
        respond(EVENING, """
                {"cardId":842,"type":"MUST_VISIT","params":{},"sourceSpan":"저녁에"},
                {"cardId":841,"type":"AVOID","params":{},"sourceSpan":"가지 말자"},
                {"cardId":845,"type":"MUST_VISIT","params":{},"sourceSpan":"저녁에"}
                """);
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("AI"));
        assertThat(jdbc.queryForList("""
                SELECT type FROM constraint_item WHERE candidate_set_id = ? AND origin = 'LLM'
                """, String.class, setId)).containsExactly("TIME_WINDOW");
    }

    @Test
    void keepsOneDisabledUserWindowWhenTheModelRequotesTheSameEvening() throws Exception {
        jdbc.update("UPDATE card SET name_desc = '늦은 저녁에 방문' WHERE card_id = 841");
        var first = answer("""
                {"constraints":[{"cardId":841,"type":"TIME_WINDOW","params":{"start":"17:00","end":"21:00"},
                "sourceSpan":"늦은 저녁에"}]}
                """);
        var second = answer(first.json().replace("늦은 저녁에", "저녁에 방문"));
        doReturn(first, second).when(model).call(anyString(), anyString());
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long id = constraintId(setId, "TIME_WINDOW");
        submit(member, patch(EDIT, id).content("""
                {"enabled":false,"params":{"start":"18:00","end":"20:00"}}
                """)).andExpect(status().isOk());
        // 원래 값이 없는 과거 USER 행은 두 인용의 원문 위치가 겹친다.
        jdbc.update("UPDATE constraint_item SET original_window_json = NULL WHERE constraint_id = ?", id);

        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].origin", contains("USER")))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].enabled", contains(false)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].params.start", contains("18:00")));
        assertThat(constraintId(setId, "TIME_WINDOW")).isEqualTo(id);
    }

    @ParameterizedTest
    @CsvSource({"아침,BREAKFAST,07:00,10:00", "점심,LUNCH,11:00,14:00"})
    void keepsEditedMealHoursAndAnIndependentEveningAfterReanalysis(
            String quote, String slot, String start, String end) throws Exception {
        jdbc.update("UPDATE card SET name_desc = ? WHERE card_id = 841", quote + " 식사. 저녁에 방문");
        respond(MEAL.formatted(slot, quote));
        long set = select();
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'MEAL_SLOT')]").isEmpty())
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].params.start", contains(start)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].params.end", contains(end)));
        long id = constraintId(set, "TIME_WINDOW");
        submit(member, patch(EDIT, id).content("""
                {"params":{"start":"12:00","end":"13:00"}}
                """)).andExpect(status().isOk());
        submit(member, patch(EDIT, id).content("{\"enabled\":false}")).andExpect(status().isOk());

        respond(MEAL.formatted(slot, quote + " 식사"), EVENING);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].params.start",
                        contains("12:00", "17:00")))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].enabled", contains(false, true)));
        doReturn(answer("{}")).when(model).call(anyString(), anyString());
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("RULE_ONLY"))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].sourceSpan", contains(quote)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].params.start", contains("12:00")))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].enabled", contains(false)));
        assertThat(constraintId(set, "TIME_WINDOW")).isEqualTo(id);
    }

    @Test
    void readsADisabledLegacyMealAsAWindowAndConvertsItOnlyWhenEdited() throws Exception {
        jdbc.update("UPDATE card SET name_desc = '점심 식사' WHERE card_id = 841");
        respond(MEAL.formatted("LUNCH", "점심 식사"));
        long set = select();
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        long id = constraintId(set, "TIME_WINDOW");
        jdbc.update("""
                UPDATE constraint_item SET type = 'MEAL_SLOT', params_json = '{"slot":"LUNCH"}' FORMAT JSON,
                    origin = 'USER', enabled = FALSE, original_window_json = NULL WHERE constraint_id = ?
                """, id);

        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'MEAL_SLOT')]").isEmpty())
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].enabled", contains(false)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].params.start", contains("11:00")));
        assertThat(constraintId(set, "MEAL_SLOT")).isEqualTo(id);
        submit(member, patch(EDIT, id).content("""
                {"params":{"start":"12:15","end":"13:15"}}
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("TIME_WINDOW"))
                .andExpect(jsonPath("$.enabled").value(false));
        assertThat(constraintId(set, "TIME_WINDOW")).isEqualTo(id);
        submit(member, patch(EDIT, id).content("{\"enabled\":true}")).andExpect(status().isOk());
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].params.start", contains("12:15")))
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].enabled", contains(true)));
        assertThat(constraintId(set, "TIME_WINDOW")).isEqualTo(id);
    }

    @Test
    void oneWindowPerMeaningSurvivesEditingReinterpretationAndPlanning() throws Exception {
        jdbc.update("UPDATE card SET name_desc = '늦은 저녁에 방문' WHERE card_id = 842");
        respond("""
                {"cardId":842,"type":"TIME_WINDOW","params":{"start":"17:00","end":"21:00"},"sourceSpan":"늦은 저녁에"},
                {"cardId":842,"type":"TIME_WINDOW","params":{"end":"21:00","start":"17:00"},"sourceSpan":"저녁에 방문"}
                """);
        long set = selectMarketForPlanning();
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].cardId", contains(842)));
        long id = constraintId(set, "TIME_WINDOW");
        submit(member, patch(EDIT, id).content("""
                {"params":{"start":"10:00","end":"12:00"}}
                """)).andExpect(status().isOk());
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].origin", contains("USER")));
        submit(member, post("/api/v1/candidate-sets/{setId}/itineraries", set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.days[*].stops[*].arriveAt", contains("10:00")));
    }

    @Test
    void editsCategoryDurationAndUsesItInThePlanWithoutReinterpretation() throws Exception {
        jdbc.update("UPDATE card SET name_desc = '시장 구경' WHERE card_id = 842");
        respond();
        long setId = selectMarketForPlanning();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long id = durationId(setId);
        long revision = revision(setId);
        for (String body : List.of("{\"enabled\":false}", "{\"params\":{\"minutes\":0}}",
                "{\"params\":{\"minutes\":1441}}", "{\"params\":{\"minutes\":20.5}}")) {
            submit(member, patch(EDIT, id).content(body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ERR_VALIDATION"));
        }
        assertThat(revision(setId)).isEqualTo(revision);
        submit(member, patch(EDIT, id).content("{\"params\":{\"minutes\":75}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.origin").value("USER"))
                .andExpect(jsonPath("$.params.minutes").value(75));
        assertMarketVisit(setId, "10:15");
        verify(model, times(1)).call(anyString(), anyString());
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].params.minutes", contains(75)));
        assertThat(durationId(setId)).isEqualTo(id);
    }

    @Test
    void editsInterpretedDurationAndKeepsTheEditedValueWithItsEvidence() throws Exception {
        respond(TWO_HOURS);
        jdbc.update("UPDATE card SET name_desc = '시장 구경 2시간' WHERE card_id = 842");
        long setId = selectMarketForPlanning();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long id = durationId(setId);
        submit(member, patch(EDIT, id).content("{\"enabled\":false}")).andExpect(status().isOk());
        submit(member, patch(EDIT, id).content("{\"params\":{\"minutes\":90}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.params.minutes").value(90))
                .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.sourceSpan").value("2시간"));
        assertMarketVisit(setId, "10:30");
        verify(model, times(1)).call(anyString(), anyString());
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].params.minutes", contains(90)));
        assertThat(durationId(setId)).isEqualTo(id);
    }

    @Test
    void keepsEditedStayWhenReanalysisProposesDifferentMinutesAndAddsAnotherCondition() throws Exception {
        jdbc.update("UPDATE card SET name_desc = '체험 1시간, 관람 30분. 꼭 방문' WHERE card_id = 842");
        respond("""
                {"cardId":842,"type":"DURATION","params":{"minutes":60},"sourceSpan":"1시간"}
                """);
        long set = selectMarketForPlanning();
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        long id = durationId(set);
        submit(member, patch(EDIT, id).content("{\"params\":{\"minutes\":75}}")).andExpect(status().isOk());

        respond("""
                {"cardId":842,"type":"DURATION","params":{"minutes":30},"sourceSpan":"30분"}
                """, """
                {"cardId":842,"type":"MUST_VISIT","params":{},"sourceSpan":"꼭"}
                """);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842 && @.type == 'DURATION')].params.minutes",
                        contains(75)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'MUST_VISIT')].origin", contains("LLM")));
        assertThat(durationId(set)).isEqualTo(id);
        assertMarketVisit(set, "10:15");
    }

    @Test
    void reinterpretingRetiresAnOldDisabledDefaultAndRestoresTheCategoryRule() throws Exception {
        respond(EVENING);
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long id = durationId(setId);
        jdbc.update("UPDATE constraint_item SET origin = 'USER', enabled = FALSE WHERE constraint_id = ?", id);
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].origin", contains("CATEGORY_RULE")))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].enabled", contains(true)));
        assertRetired(id, false);
    }

    @ParameterizedTest
    @CsvSource({"시장 구경 2시간, false", "시장 구경 2시간(120분), true", "이동 2시간, false"})
    void disablingAnExplicitStayUsesTheCategoryDurationUntilReenabled(String description, boolean duplicate)
            throws Exception {
        jdbc.update("UPDATE card SET name_desc = ? WHERE card_id = 842", description);
        // 이동시간을 체류시간으로 오해한 응답도 사용자가 직접 해제할 수 있어야 한다.
        if (duplicate) {
            respond(TWO_HOURS, HUNDRED_TWENTY_MINUTES);
        } else {
            respond(TWO_HOURS);
        }
        long setId = selectMarketForPlanning();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].sourceSpan", contains("2시간")));
        long id = durationId(setId);
        assertMarketVisit(setId, "11:00");

        submit(member, patch(EDIT, id).content("{\"enabled\":false}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.origin").value("USER"))
                .andExpect(jsonPath("$.params.minutes").value(120));
        assertMarketVisit(setId, "09:45");
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].enabled", contains(false)));
        assertMarketVisit(setId, "09:45");

        submit(member, patch(EDIT, id).content("{\"enabled\":true}")).andExpect(status().isOk());
        assertMarketVisit(setId, "11:00");
    }

    @Test
    void reinterpretingLegacyDuplicatesKeepsTheOldestDisabledEditAndRetiresTheOthers() throws Exception {
        respond(TWO_HOURS);
        jdbc.update("UPDATE card SET name_desc = '시장 구경 2시간(120분)' WHERE card_id = 842");
        long setId = selectMarketForPlanning();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long first = durationId(setId);
        submit(member, patch(EDIT, first).content("{\"enabled\":true}")).andExpect(status().isOk());
        respond(TWO_HOURS, HUNDRED_TWENTY_MINUTES);
        for (var span : List.of("120분", "2시간")) {
            jdbc.update("""
                    INSERT INTO constraint_item
                        (candidate_set_id, card_id, type, params_json, source_span, origin, enabled)
                    SELECT candidate_set_id, card_id, type, params_json, ?, origin, FALSE
                    FROM constraint_item WHERE constraint_id = ?
                    """, span, first);
        }
        var ids = jdbc.queryForList("""
                SELECT constraint_id FROM constraint_item WHERE candidate_set_id = ? AND card_id = 842
                ORDER BY constraint_id
                """, Long.class, setId);
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].enabled", contains(false)))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].sourceSpan", contains("120분")));
        assertThat(durationId(setId)).isEqualTo(ids.get(1));
        assertRetired(first, true);
        assertRetired(ids.getLast(), false);
        assertMarketVisit(setId, "09:45");
    }

    /** 숙소와 같은 위치의 시장만 선택해 이동시간과 관계없이 방문 조건을 검증한다. */
    private long selectMarketForPlanning() throws Exception {
        jdbc.update("UPDATE board SET lodging_place_id = 831 WHERE board_id = 811");
        var response = submit(member, post(SELECT).content("{\"cardIds\":[842]}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).get("candidateSetId").asLong();
    }

    private void assertMarketVisit(long setId, String departure) throws Exception {
        submit(member, post("/api/v1/candidate-sets/{setId}/itineraries", setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.days[*].stops[*].cardId", contains(842)))
                .andExpect(jsonPath("$.days[*].stops[*].arriveAt", contains("09:00")))
                .andExpect(jsonPath("$.days[*].stops[*].departAt", contains(departure)));
    }

    @Test
    void schedulesManuallySetDateAndTimeWindowWithoutReinterpretation() throws Exception {
        jdbc.update("UPDATE card SET name_desc = '시장 구경' WHERE card_id = 842");
        respond();
        long setId = selectMarketForPlanning();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());

        submit(member, patch(SET_CONDITION, setId, 842, "DAY_PIN").content("{\"params\":{\"day\":3}}"))
                .andExpect(status().isBadRequest());
        submit(member, patch(SET_CONDITION, setId, 842, "DAY_PIN").content("{\"params\":{\"day\":2}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.origin").value("USER"));
        for (int i = 0; i < 2; i++) {
            submit(member, patch(SET_CONDITION, setId, 842, "TIME_WINDOW")
                    .content("{\"params\":{\"start\":\"10:00\",\"end\":\"11:00\"}}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
        }
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM constraint_item WHERE candidate_set_id = ? AND card_id = 842
                AND type = 'TIME_WINDOW' AND retired_at IS NULL
                """, Long.class, setId)).isOne();
        submit(member, post("/api/v1/candidate-sets/{setId}/itineraries", setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.days[0].stops").isEmpty())
                .andExpect(jsonPath("$.days[1].stops[0].cardId").value(842))
                .andExpect(jsonPath("$.days[1].stops[0].arriveAt").value("10:00"));
        verify(model, times(1)).call(anyString(), anyString());

        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')].params.day", contains(2)))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842 && @.type == 'TIME_WINDOW')].params.start",
                        contains("10:00")));
    }

    @Test
    void minutesInsideALongerDurationDoNotKeepAnObsoleteEdit() throws Exception {
        respond("""
                {"cardId":842,"type":"DURATION","params":{"minutes":30},"sourceSpan":"30분"}
                """);
        jdbc.update("UPDATE card SET name_desc = '체험 30분' WHERE card_id = 842");
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].params.minutes", contains(30)));
        long id = durationId(setId);
        submit(member, patch(EDIT, id).content("{\"enabled\":false}")).andExpect(status().isOk());
        simulateLegacySnapshot(setId, 842, "체험 1시간 30분");
        respond("""
                {"cardId":842,"type":"DURATION","params":{"minutes":90},"sourceSpan":"1시간 30분"}
                """);

        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].origin", contains("LLM")))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].enabled", contains(true)))
                .andExpect(jsonPath("$.constraints[?(@.cardId == 842)].params.minutes", contains(90)));
        assertRetired(id, false);
        submit(member, patch(EDIT, id).content("{\"enabled\":true}")).andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @CsvSource({"첫날,1,1일차,1,2", "마지막 날,-1,2일차,2,1", "2일차,2,마지막 날,-1,1", "도착한 날,1,첫날,1,2"})
    void keepsEditedDayWhenModelQuotesAnotherNameForTheSameDay(
            String original, int firstDay, String next, int nextDay, int edited) throws Exception {
        jdbc.update("UPDATE card SET name_desc = ? WHERE card_id = 842", original + "(" + next + ") 방문");
        String proposal = """
                {"cardId":842,"type":"DAY_PIN","params":{"day":%d},"sourceSpan":"%s"}
                """;
        respond(proposal.formatted(firstDay, original));
        long set = selectMarketForPlanning();
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        long id = constraintId(set, "DAY_PIN");
        submit(member, patch(EDIT, id).content("""
                {"params":{"day":%d}}
                """.formatted(edited))).andExpect(status().isOk());

        respond(proposal.formatted(nextDay, next));
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')].params.day", contains(edited)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')].origin", contains("USER")));
        assertThat(constraintId(set, "DAY_PIN")).isEqualTo(id);
        submit(member, post("/api/v1/candidate-sets/{setId}/itineraries", set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.days[" + (edited - 1) + "].stops[*].cardId", contains(842)));
    }

    @Test
    void keepsEditedDayWhenOnlyModelOutputChanges() throws Exception {
        jdbc.update("UPDATE card SET name_desc = '첫날 방문. 둘째 날 재방문' WHERE card_id = 841");
        long set = select();
        respond("""
                {"cardId":841,"type":"DAY_PIN","params":{"day":1},"sourceSpan":"첫날"}
                """);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        long id = constraintId(set, "DAY_PIN");
        submit(member, patch(EDIT, id).content("""
                {"params":{"day":2}}
                """)).andExpect(status().isOk());
        respond("""
                {"cardId":841,"type":"UNSUPPORTED","params":{},"sourceSpan":"첫날 방문. 둘째 날 재방문"}
                """);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')].origin", contains("USER")))
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')].params.day", contains(2)));
    }

    @Test
    void doesNotReapplyAnEditedDayAfterItBecomesOneOfTheAlternatives() throws Exception {
        respond("""
                {"cardId":841,"type":"DAY_PIN","params":{"day":1},"sourceSpan":"첫날"}
                """);
        jdbc.update("UPDATE card SET name_desc = '첫날' WHERE card_id = 841");
        long set = select();
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        long id = constraintId(set, "DAY_PIN");
        submit(member, patch(EDIT, id).content("""
                {"params":{"day":2}}
                """)).andExpect(status().isOk());
        simulateLegacySnapshot(set, 841, "첫날이나 둘째 날");
        submit(member, patch(EDIT, id).content("{\"enabled\":true}")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERR_CANDIDATE_SET_STALE"));
        respond("""
                {"cardId":841,"type":"UNSUPPORTED","params":{},"sourceSpan":"첫날이나 둘째 날"}
                """);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')]").isEmpty())
                .andExpect(jsonPath("$.constraints[?(@.type == 'UNSUPPORTED')].enabled", contains(false)));
        assertRetired(id, true);
    }

    @Test
    void keepsTheEditedDayAndAddsAnotherDayWithAnOverlappingNumber() throws Exception {
        respond(DAY_ONE);
        jdbc.update("UPDATE board SET end_date = '2026-12-30' WHERE board_id = 811");
        jdbc.update("UPDATE card SET name_desc = '1일차 방문. 11일차 재방문.' WHERE card_id = 841");
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long id = constraintId(setId, "DAY_PIN");
        submit(member, patch(EDIT, id).content("""
                {"params":{"day":2}}
                """)).andExpect(status().isOk());
        respond(DAY_ONE, DAY_ELEVEN);
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')].params.day", contains(2, 11)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')].origin", contains("USER", "LLM")));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void disabledFirstDayDoesNotHideTheEleventhDay(boolean legacy) throws Exception {
        respond(DAY_ONE);
        jdbc.update("UPDATE board SET end_date = '2026-12-30' WHERE board_id = 811");
        jdbc.update("UPDATE card SET name_desc = '1일차' WHERE card_id = 841");
        long setId = select();
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated());
        long id = constraintId(setId, "DAY_PIN");
        submit(member, patch(EDIT, id).content("{\"enabled\":false}")).andExpect(status().isOk());
        if (legacy) {
            jdbc.update("UPDATE constraint_item SET original_window_json = NULL WHERE constraint_id = ?", id);
        }
        simulateLegacySnapshot(setId, 841, "11일차");
        respond(DAY_ELEVEN);
        submit(member, post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')].params.day", contains(11)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')].enabled", contains(true)));
        assertRetired(id, false);
    }

    /** 스냅샷 도입 전에 설명만 바뀌어 이전 조건과 다른 설명으로 이관된 묶음을 재현한다. */
    private void simulateLegacySnapshot(long setId, long cardId, String description) {
        jdbc.update("UPDATE candidate_item SET name_desc = ? WHERE candidate_set_id = ? AND card_id = ?",
                description, setId, cardId);
        jdbc.update("UPDATE candidate_set SET revision = revision + 1 WHERE candidate_set_id = ?", setId);
    }

    /** 테스트가 직접 지정한 응답만 반환한다. 카드 설명의 의미는 해석하지 않는다. */
    private void respond(String... rows) {
        doReturn(constraints(rows)).when(model).call(anyString(), anyString());
    }

    private static Answer constraints(String... rows) {
        return answer("{\"constraints\":[" + String.join(",", rows) + "]}");
    }

    private static Answer answer(String body) {
        return new Answer(body, 100, 50);
    }

    private long durationId(long setId) {
        return jdbc.queryForObject("""
                SELECT constraint_id FROM constraint_item
                WHERE candidate_set_id = ? AND card_id = 842 AND type = 'DURATION' AND retired_at IS NULL
                """, Long.class, setId);
    }

    private void assertRetired(long id, boolean enabled) {
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM constraint_item WHERE constraint_id = ?
                AND origin = 'USER' AND retired_at IS NOT NULL AND enabled = ?
                """, Long.class, id, enabled)).isOne();
    }

    private void assertPlan(String traceId, StatusCode status, String outcome) {
        assertThat(spans.getFinishedSpanItems()).filteredOn(span -> span.getName().equals("plan"))
                .singleElement().satisfies(span -> {
                    assertThat(span.getTraceId()).isEqualTo(traceId);
                    assertThat(span.getStatus().getStatusCode()).isEqualTo(status);
                    assertThat(span.getAttributes().get(stringKey("langfuse.observation.metadata.outcome")))
                            .isEqualTo(outcome);
                });
    }

    private long select() throws Exception {
        return selectWithMissingLocations();
    }

    private long selectWithMissingLocations(Integer... missing) throws Exception {
        var response = submit(member, post(SELECT).content(CARDS))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cardIds", contains(841, 842)))
                .andExpect(jsonPath("$.missingLocationCardIds", equalTo(List.of(missing))))
                .andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).get("candidateSetId").asLong();
    }

    private long revision(long setId) {
        return jdbc.queryForObject("SELECT revision FROM candidate_set WHERE candidate_set_id = ?", Long.class, setId);
    }

    private long constraintId(long setId, String type) {
        return jdbc.queryForObject("SELECT constraint_id FROM constraint_item WHERE candidate_set_id = ? AND type = ?",
                Long.class, setId, type);
    }

    private ResultActions submit(MockHttpSession session, MockHttpServletRequestBuilder request) throws Exception {
        var csrf = mvc.perform(get("/api/v1/auth/csrf").session(session)).andReturn().getResponse();
        var token = json.readValue(csrf.getContentAsByteArray(), CsrfResponse.class);
        return mvc.perform(request.session(session).header(token.headerName(), token.token())
                .contentType(MediaType.APPLICATION_JSON));
    }

    private static MockHttpSession session(long userId) {
        var session = new MockHttpSession();
        var auth = UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(userId, "후보 검수 계정"), null, List.of());
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(auth));
        return session;
    }
}
