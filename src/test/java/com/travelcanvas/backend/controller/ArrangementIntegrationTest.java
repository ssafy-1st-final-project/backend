package com.travelcanvas.backend.controller;

import java.util.HashSet;
import java.util.List;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.config.InMemoryTracingConfig;
import com.travelcanvas.backend.model.dto.arrange.ArrangementRequest;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse.Point;
import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.service.ai.AiModel.Answer;
import com.travelcanvas.backend.model.service.arrange.ArrangementModel;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import static io.opentelemetry.api.common.AttributeKey.stringKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"AI_PAID_CALLS_ENABLED=false", "AI_PROVIDER=OPENAI"})
@AutoConfigureMockMvc
@Import(InMemoryTracingConfig.class)
@ActiveProfiles({"local", "test-db"})
@Transactional
class ArrangementIntegrationTest {
    private static final String PATH = "/api/v1/boards/{boardId}/arrangements";
    private static final String APPLY = "/api/v1/arrangements/{arrangementId}/apply";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private InMemorySpanExporter spans;
    @MockitoBean private ArrangementModel model;
    private final MockHttpSession member = session(301);

    @BeforeEach
    void prepare() {
        spans.reset();
        when(model.name()).thenReturn("test-model");
        when(model.call(anyString(), anyString())).thenReturn(new Answer("""
                {"assignments":[
                  {"cardId":332,"axis":"REGION","key":"동부","sourceSpan":"성산"},
                  {"cardId":332,"axis":"THEME","key":"카페·디저트","sourceSpan":"카페"}
                ]}
                """, 100, 50));
        jdbc.update("""
                INSERT INTO user_account (user_id, provider, provider_user_id, nickname, onboarded)
                VALUES (301, 'KAKAO', '31001', '작성자', TRUE), (302, 'KAKAO', '31002', '다른 사람', TRUE),
                       (303, 'KAKAO', '31003', '가입 전', FALSE)
                """);
        jdbc.update("""
                INSERT INTO board (board_id, title, start_date, end_date, day_start, day_end, invite_token)
                VALUES (301, '제주', '2026-12-20', '2026-12-21', '09:00', '18:00', 'arrange-board'),
                       (302, '빈 보드', '2026-12-20', '2026-12-21', '09:00', '18:00', 'arrange-empty')
                """);
        jdbc.update("""
                INSERT INTO member (member_id, board_id, user_id, alias)
                VALUES (311, 301, 301, 'M1'), (312, 302, 301, 'M1')
                """);
        jdbc.update("""
                INSERT INTO place (place_id, external_id, name, address, lcls_code, lat, lng)
                VALUES (321, 'arr-1', '월정리점', '제주특별자치도 제주시 구좌읍 월정리', 'FD050100', 33, 126)
                """);
        jdbc.update("""
                INSERT INTO card (card_id, board_id, author_member_id, category, name_desc, place_id,
                                  pos_x, pos_y, version, deactivated_at)
                VALUES (331, 301, 311, '음식·카페', '애월 식당', 321, 7, 8, 2, NULL),
                       (332, 301, 311, '음식·카페', '성산 바다 전망 카페', NULL, 1, 2, 3, NULL),
                       (333, 301, 311, '숙소', NULL, NULL, 1, 2, 4, NULL),
                       (334, 301, 311, '기타', '서귀포', NULL, 1, 2, 5, NULL),
                       (335, 301, 311, '체험', '애월', NULL, 1, 2, 6, CURRENT_TIMESTAMP)
                """);
    }

    @Test
    void previewsBothAxesWithoutMovingCardsOrExposingDeactivatedOnes() throws Exception {
        var before = jdbc.queryForList("SELECT * FROM card WHERE board_id = 301 ORDER BY card_id");
        for (String axis : List.of("REGION", "THEME")) {
            var response = request(member, 301, axis)
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PREVIEW"))
                    .andExpect(jsonPath("$.mode").value("AI")).andExpect(jsonPath("$.axis").value(axis))
                    .andExpect(jsonPath("$.items.length()").value(4))
                    .andExpect(jsonPath("$.items[0].cardId").value(331))
                    .andExpect(jsonPath("$.items[0].region.key").value("동부"))
                    .andExpect(jsonPath("$.items[0].theme.key").value("카페·디저트"))
                    .andExpect(jsonPath("$.items[0].region.origin").value("RULE"))
                    .andExpect(jsonPath("$.items[1].region.sourceSpan").value("성산"))
                    .andExpect(jsonPath("$.items[1].theme.sourceSpan").value("카페"))
                    .andExpect(jsonPath("$.items[1].theme.origin").value("LLM"))
                    .andReturn().getResponse();
            var body = json.readValue(response.getContentAsByteArray(), ArrangementResponse.class);
            var groups = body.groups();
            assertThat(groups.getFirst().key()).isEqualTo(axis.equals("REGION") ? "동부" : "카페·디저트");
            assertThat(groups.getFirst().cardCount()).isEqualTo(2);
            assertThat(groups.getLast().key()).isEqualTo("UNCLASSIFIED");
            assertThat(groups.getLast().cardCount()).isEqualTo(axis.equals("REGION") ? 2 : 1);
            var points = new HashSet<Point>();
            for (var item : body.items()) {
                assertThat(points.add(item.to())).isTrue();
                assertThat(jdbc.queryForObject("""
                        SELECT COUNT(*) FROM arrangement_item i JOIN card c ON c.card_id = i.card_id
                        WHERE i.arrangement_id = ? AND i.card_id = ? AND i.card_version = c.version
                        AND i.from_x = c.pos_x AND i.from_y = c.pos_y AND i.to_x = ? AND i.to_y = ?
                        """, Long.class, body.arrangementId(), item.cardId(), item.to().x(), item.to().y())).isOne();
            }
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM arrangement WHERE arrangement_id = ? AND requested_by = 301
                    AND board_id = 301 AND status = 'PREVIEW' AND model = 'test-model'
                    """, Long.class, body.arrangementId())).isOne();
        }
        assertThat(jdbc.queryForList("SELECT * FROM card WHERE board_id = 301 ORDER BY card_id")).isEqualTo(before);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM ai_call_log WHERE board_id = 301 AND purpose = 'ARRANGE'
                AND model = 'test-model' AND est_cost_usd = 0.000700 AND LENGTH(prompt_hash) = 64 AND status = 'SUCCESS'
                """, Long.class)).isEqualTo(2);
    }

    @Test
    void switchesAxesWithOneClassificationAndAppliesTheSelectedLayout() throws Exception {
        var region = preview("REGION", null);
        var theme = preview("THEME", region.arrangementId());
        var again = preview("REGION", theme.arrangementId());

        assertThat(List.of(region.arrangementId(), theme.arrangementId(), again.arrangementId()))
                .doesNotHaveDuplicates();
        assertThat(theme.groups().getFirst().key()).isEqualTo("카페·디저트");
        assertThat(theme.items().get(1).theme()).isEqualTo(region.items().get(1).theme());
        assertThat(theme.items().getLast().to()).isNotEqualTo(region.items().getLast().to());
        assertThat(again.items()).isEqualTo(region.items());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE board_id = 301", Long.class)).isOne();

        apply(again.arrangementId(), member).andExpect(status().isOk()).andExpect(jsonPath("$.movedCount").value(4));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE card SET version = version + 1 WHERE card_id = 332",
            "UPDATE card SET deactivated_at = CURRENT_TIMESTAMP WHERE card_id = 334",
            "UPDATE card SET deactivated_at = NULL WHERE card_id = 335",
            "UPDATE card SET card_id = 336 WHERE card_id = 334",
            "UPDATE arrangement SET requested_by = 302 WHERE board_id = 301",
            "UPDATE arrangement SET board_id = 302 WHERE board_id = 301",
            "UPDATE arrangement SET status = 'APPLIED' WHERE board_id = 301",
            "UPDATE arrangement SET mode = 'RULE_ONLY' WHERE board_id = 301",
            "UPDATE arrangement SET model = 'old-model' WHERE board_id = 301",
            "UPDATE arrangement SET prompt_hash = 'old-hash' WHERE board_id = 301",
            "UPDATE arrangement SET axis = 'THEME' WHERE board_id = 301"
    })
    void classifiesAgainWhenCardsOrSourcePreviewDoNotMatch(String change) throws Exception {
        var source = preview("REGION", null);
        assertThat(jdbc.update(change)).isOne();
        preview("THEME", source.arrangementId());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE board_id = 301", Long.class))
                .isEqualTo(2);
    }

    private ArrangementResponse preview(String axis, Long sourceId) throws Exception {
        var response = request(member, 301, axis, sourceId).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("AI")).andExpect(jsonPath("$.axis").value(axis))
                .andReturn().getResponse();
        return json.readValue(response.getContentAsByteArray(), ArrangementResponse.class);
    }

    @AfterTransaction
    void removeCallLogsCommittedByBatchWorkers() {
        // 병렬 호출의 장부는 테스트 스레드 트랜잭션과 별도로 커밋된다.
        jdbc.update("DELETE FROM ai_call_log WHERE board_id = 301 AND purpose = 'ARRANGE' AND model = 'test-model'");
    }

    @Test
    void laysOutThirtyActiveCardsWithoutOmissionsOrOverlappingTargets() throws Exception {
        jdbc.update("""
                INSERT INTO place (place_id, external_id, name, address, lat, lng)
                VALUES (322, 'arr-2', '애월 기념품', '제주시 애월읍', 33, 126)
                """);
        for (long id = 336; id <= 361; id++) {
            jdbc.update("""
                    INSERT INTO card (card_id, board_id, author_member_id, category, name_desc, place_id, pos_x, pos_y)
                    VALUES (?, 301, 311, '쇼핑', '애월 기념품', 322, 0, 0)
                    """, id);
        }
        var response = request(member, 301, "REGION").andExpect(status().isCreated()).andReturn().getResponse();
        assertTrace(response.getHeader("X-Trace-Id"), StatusCode.UNSET, "AI");
        var body = json.readValue(response.getContentAsByteArray(), ArrangementResponse.class);
        assertThat(body.groups()).extracting(ArrangementResponse.Group::cardCount).containsExactly(2, 26, 2);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM ai_call_log WHERE board_id = 301 AND status = 'SUCCESS' AND trace_id = ?
                """, Long.class, response.getHeader("X-Trace-Id"))).isEqualTo(3);
        assertThat(body.items()).hasSize(30);
        assertThat(body.items()).extracting(ArrangementResponse.Item::cardId).doesNotHaveDuplicates()
                .doesNotContain(335L);
        assertThat(body.items()).extracting(ArrangementResponse.Item::to).doesNotHaveDuplicates();
        var targets = body.items().stream().map(ArrangementResponse.Item::to).toList();
        for (int i = 0; i < targets.size(); i++) {
            var first = targets.get(i);
            for (var second : targets.subList(i + 1, targets.size())) {
                assertThat(Math.abs(first.x() - second.x()) >= 220 || Math.abs(first.y() - second.y()) >= 271)
                        .as("%s와 %s의 카드 영역", first, second).isTrue();
            }
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM arrangement_item WHERE arrangement_id = ?",
                Long.class, body.arrangementId())).isEqualTo(30);
    }

    @Test
    void appliesOnceAndSkipsOnlyTheCardMovedAfterPreview() throws Exception {
        var response = request(member, 301, "REGION").andExpect(status().isCreated()).andReturn().getResponse();
        var preview = json.readValue(response.getContentAsByteArray(), ArrangementResponse.class);
        jdbc.update("UPDATE card SET pos_x = 900, pos_y = 400, version = version + 1 WHERE card_id = 332");

        apply(preview.arrangementId(), member).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.movedCount").value(3))
                .andExpect(jsonPath("$.skippedCount").value(1))
                .andExpect(jsonPath("$.skippedCardIds", contains(332)));

        for (var item : preview.items()) {
            var card = jdbc.queryForMap("SELECT pos_x, pos_y, version FROM card WHERE card_id = ?", item.cardId());
            if (item.cardId() == 332) {
                assertThat(card).containsEntry("pos_x", 900).containsEntry("pos_y", 400).containsEntry("version", 4);
            } else {
                assertThat(card).containsEntry("pos_x", item.to().x()).containsEntry("pos_y", item.to().y());
            }
        }
        var applied = jdbc.queryForList("SELECT pos_x, pos_y, version FROM card WHERE board_id = 301 ORDER BY card_id");
        apply(preview.arrangementId(), member).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERR_ARRANGEMENT_STALE"));
        assertThat(jdbc.queryForList("SELECT pos_x, pos_y, version FROM card WHERE board_id = 301 ORDER BY card_id"))
                .isEqualTo(applied);
    }

    @Test
    void forbidsApplyingAnotherMembersPreviewAndSkipsDeletedCards() throws Exception {
        var response = request(member, 301, "REGION").andExpect(status().isCreated()).andReturn().getResponse();
        var preview = json.readValue(response.getContentAsByteArray(), ArrangementResponse.class);
        long id = preview.arrangementId();
        jdbc.update("INSERT INTO member (member_id, board_id, user_id, alias) VALUES (313, 301, 302, 'M2')");

        apply(id, session(302)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_BOARD_FORBIDDEN"));
        jdbc.update("UPDATE card SET deactivated_at = CURRENT_TIMESTAMP WHERE card_id = 334");
        apply(id, member).andExpect(status().isOk())
                .andExpect(jsonPath("$.movedCount").value(3))
                .andExpect(jsonPath("$.skippedCardIds", contains(334)));
    }

    private ResultActions apply(long id, MockHttpSession session) throws Exception {
        var csrf = mvc.perform(get("/api/v1/auth/csrf").session(session)).andReturn().getResponse();
        var token = json.readValue(csrf.getContentAsByteArray(), CsrfResponse.class);
        return mvc.perform(post(APPLY, id).session(session).header(token.headerName(), token.token()));
    }

    @Test
    void keepsFailureOnAxisSwitchAndCallsTheModelAgainOnlyOnExplicitRetry() throws Exception {
        when(model.call(anyString(), anyString())).thenThrow(new IllegalStateException("private detail"))
                .thenReturn(new Answer("{\"assignments\":[]}", 10, 5));
        var failed = request(member, 301, "REGION").andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("RULE_ONLY")).andExpect(jsonPath("$.reason").value("MODEL_FAILED"))
                .andReturn().getResponse();
        var first = json.readValue(failed.getContentAsByteArray(), ArrangementResponse.class);
        request(member, 301, "THEME", first.arrangementId()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("RULE_ONLY")).andExpect(jsonPath("$.reason").value("MODEL_FAILED"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE board_id = 301", Long.class)).isOne();

        var retry = preview("THEME", null);
        assertThat(retry.reason()).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE board_id = 301", Long.class))
                .isEqualTo(2);
    }

    @Test
    void skipsModelForFullyClassifiedAndEmptyTextCards() throws Exception {
        jdbc.update("UPDATE card SET name_desc = NULL WHERE board_id = 301");
        var response = request(member, 301, "THEME").andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("RULE_ONLY"))
                .andExpect(jsonPath("$.reason").value("NO_MODEL_NEEDED"))
                .andExpect(jsonPath("$.items[1].theme.key").value("숙박")).andReturn().getResponse();
        assertTrace(response.getHeader("X-Trace-Id"), StatusCode.UNSET, "RULE_ONLY");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE board_id = 301", Long.class)).isZero();
    }

    @ParameterizedTest
    @CsvSource({"404,NOT_FOUND", "403,BOARD_FORBIDDEN"})
    void tracesFailedPreviewSaveAfterSuccessfulClassification(int statusCode, String outcome) throws Exception {
        doAnswer(invocation -> {
            // 모델 응답을 기다리는 동안 보드가 삭제되거나 요청자가 탈퇴한 상황이다.
            if (statusCode == 404) {
                jdbc.update("UPDATE board SET deactivated_at = CURRENT_TIMESTAMP WHERE board_id = 301");
            } else {
                jdbc.update("UPDATE user_account SET deleted_at = CURRENT_TIMESTAMP WHERE user_id = 301");
            }
            return new Answer("{\"assignments\":[]}", 100, 50);
        }).when(model).call(anyString(), anyString());

        var response = request(member, 301, "REGION").andExpect(status().is(statusCode))
                .andExpect(jsonPath("$.code").value("ERR_" + outcome)).andReturn().getResponse();
        var traceId = response.getHeader("X-Trace-Id");
        assertTrace(traceId, StatusCode.ERROR, outcome);
        assertThat(jdbc.queryForObject("""
                SELECT trace_id FROM ai_call_log WHERE board_id = 301 AND purpose = 'ARRANGE' AND status = 'SUCCESS'
                """, String.class)).isEqualTo(traceId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM arrangement WHERE board_id = 301", Long.class)).isZero();
    }

    @Test
    void rejectsMissingAccessBadAxisAndEmptyBoardsBeforeCallingModel() throws Exception {
        request(new MockHttpSession(), 301, "THEME").andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("X-Trace-Id"));
        request(session(302), 301, "THEME").andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("X-Trace-Id"))
                .andExpect(jsonPath("$.code").value("ERR_BOARD_FORBIDDEN"));
        request(session(303), 301, "THEME").andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("X-Trace-Id"))
                .andExpect(jsonPath("$.code").value("ERR_ONBOARDING_REQUIRED"));
        mvc.perform(post(PATH, 301).session(member)).andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("X-Trace-Id"));
        request(member, 399, "REGION").andExpect(status().isNotFound())
                .andExpect(header().doesNotExist("X-Trace-Id"));
        request(member, 301, "WRONG").andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("X-Trace-Id"))
                .andExpect(jsonPath("$.code").value("ERR_INVALID_AXIS"));
        request(member, 302, "REGION").andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("X-Trace-Id"))
                .andExpect(jsonPath("$.code").value("ERR_NO_CARDS"));
        assertThat(spans.getFinishedSpanItems()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM arrangement WHERE board_id = 301", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE board_id = 301", Long.class)).isZero();
    }

    private void assertTrace(String traceId, StatusCode status, String outcome) {
        assertThat(traceId).matches("[0-9a-f]{32}");
        var finished = spans.getFinishedSpanItems();
        assertThat(finished).filteredOn(span -> span.getName().equals("arrange")).singleElement().satisfies(span -> {
            assertThat(span.getStatus().getStatusCode()).isEqualTo(status);
            assertThat(span.getAttributes().get(stringKey("langfuse.observation.metadata.outcome"))).isEqualTo(outcome);
        });
        assertThat(finished).allSatisfy(span -> {
            assertThat(span.getTraceId()).isEqualTo(traceId);
            assertThat(span.getEvents()).isEmpty();
            assertThat(span.toString()).doesNotContain("성산", "서귀포", "작성자", "sourceSpan",
                    "langfuse.observation.input", "langfuse.observation.output", "보드를 찾을 수 없습니다", "보드 참여자만");
        });
    }

    private MockHttpSession session(long userId) {
        var session = new MockHttpSession();
        var account = new AccountPrincipal(userId, "test");
        var auth = UsernamePasswordAuthenticationToken.authenticated(account, null, List.of());
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(auth));
        return session;
    }

    private ResultActions request(MockHttpSession session, long board, String axis) throws Exception {
        return request(session, board, axis, null);
    }

    private ResultActions request(MockHttpSession session, long board, String axis, Long sourceId) throws Exception {
        var csrf = mvc.perform(get("/api/v1/auth/csrf").session(session)).andReturn().getResponse();
        var token = json.readValue(csrf.getContentAsByteArray(), CsrfResponse.class);
        var request = ArrangementRequest.builder().axis(axis).sourceArrangementId(sourceId).build();
        return mvc.perform(post(PATH, board).session(session).header(token.headerName(), token.token())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(request)));
    }
}
