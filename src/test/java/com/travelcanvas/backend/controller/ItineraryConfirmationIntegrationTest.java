package com.travelcanvas.backend.controller;

import java.util.List;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "AI_PAID_CALLS_ENABLED=false")
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test-db"})
@Transactional
class ItineraryConfirmationIntegrationTest {
    private static final String CONFIRM = "/api/v1/itineraries/{id}/confirm";
    private static final String HISTORY = "/api/v1/boards/{boardId}/confirmed-itineraries";
    private static final String DETAIL = HISTORY + "/{itineraryId}";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    private final MockHttpSession member = session(3901);

    @BeforeEach
    void prepare() {
        jdbc.update("""
                INSERT INTO user_account (user_id, provider, provider_user_id, nickname, onboarded)
                VALUES (3901, 'KAKAO', '3901', '일행', TRUE), (3902, 'KAKAO', '3902', '외부인', TRUE),
                       (3903, 'KAKAO', '3903', '다른 일행', TRUE)
                """);
        jdbc.update("""
                INSERT INTO place (place_id, external_id, name, lat, lng)
                VALUES (3991, 'confirm-place', '제주 기념품점', 33.51, 126.51)
                """);
        // 숙소 건물 안에 있는 가게를 방문해 외부 이동 시간 조회 없이 계산한다.
        jdbc.update("""
                INSERT INTO board (board_id, title, start_date, end_date, day_start, day_end,
                                   invite_token, lodging_place_id)
                VALUES (3911, '제주', '2027-01-15', '2027-01-15', '09:00', '18:00', 'confirm-board', 3991)
                """);
        jdbc.update("""
                INSERT INTO member (member_id, board_id, user_id, alias)
                VALUES (3921, 3911, 3901, 'M1'), (3923, 3911, 3903, 'M2')
                """);
        jdbc.update("""
                INSERT INTO card (card_id, board_id, author_member_id, category, place_id, pos_x, pos_y)
                VALUES (3951, 3911, 3921, '쇼핑', 3991, 1, 2), (3952, 3911, 3921, '기타', NULL, 3, 4)
                """);
    }

    @Test
    void anotherMemberCanConfirmTheSameDraftAfterCardDeletionAndRetry() throws Exception {
        var draft = createDraft();
        long id = draft.itineraryId();
        submit(member, delete("/api/v1/cards/3951")).andExpect(status().isNoContent());
        submit(member, delete("/api/v1/cards/3952")).andExpect(status().isNoContent());
        assertThat(savedStatus(id)).isEqualTo("DRAFT");

        var participant = session(3903);
        for (int attempt = 0; attempt < 2; attempt++) {
            submit(participant, post(CONFIRM, id)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.itineraryId").value(id))
                    .andExpect(jsonPath("$.status").value("CONFIRMED"));
        }
        assertThat(savedStatus(id)).isEqualTo("CONFIRMED");
        var snapshot = jdbc.queryForObject("""
                SELECT card_snapshot_json FROM itinerary_stop WHERE itinerary_id = ? AND card_id = 3951
                """, String.class, id);
        assertThat(json.readTree(snapshot).path("displayName").asString()).isEqualTo("제주 기념품점");
        mvc.perform(get(HISTORY, 3911).session(participant)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].visitCount").value(1))
                .andExpect(jsonPath("$.items[0].excludedCount").value(1));
        var detail = mvc.perform(get(DETAIL, 3911, id).session(participant)).andExpect(status().isOk())
                .andExpect(jsonPath("$.exclusions[0].reasonCode").value("NO_LOCATION"))
                .andReturn().getResponse();
        assertThat(json.readValue(detail.getContentAsByteArray(), ItineraryResponse.class))
                .isEqualTo(draft.toBuilder().status("CONFIRMED").build());
    }

    @Test
    void listsOnlyConfirmedPlansInConfirmationOrderAndKeepsThatOrderOnRetry() throws Exception {
        long first = createDraft().itineraryId();
        long second = createDraft().itineraryId();
        mvc.perform(get(HISTORY, 3911).session(member)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get("/api/v1/me/boards").session(member)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].confirmed").value(false));
        mvc.perform(get(DETAIL, 3911, first).session(member)).andExpect(status().isNotFound());

        submit(member, post(CONFIRM, second)).andExpect(status().isOk());
        // H2는 한 트랜잭션에서 현재 시각이 같을 수 있어 먼저 확정한 시각을 고정한다.
        jdbc.update("UPDATE itinerary SET confirmed_at = '2020-01-01 12:00:00' WHERE itinerary_id = ?", second);
        submit(member, post(CONFIRM, first)).andExpect(status().isOk());
        submit(member, post(CONFIRM, second)).andExpect(status().isOk());
        createDraft();

        mvc.perform(get("/api/v1/me/boards").session(session(3903))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].confirmed").value(true));
        mvc.perform(get(HISTORY, 3911).session(member)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].itineraryId").value(first))
                .andExpect(jsonPath("$.items[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.items[0].confirmedAt").isNotEmpty())
                .andExpect(jsonPath("$.items[1].itineraryId").value(second));
        mvc.perform(get(DETAIL, 3911, second).session(member)).andExpect(status().isOk())
                .andExpect(jsonPath("$.itineraryId").value(second));
    }

    @Test
    void keepsLegacyConfirmationsWithoutInventingAConfirmationTime() throws Exception {
        long legacy = createDraft().itineraryId();
        jdbc.update("UPDATE itinerary SET status = 'CONFIRMED' WHERE itinerary_id = ?", legacy);
        long recent = createDraft().itineraryId();
        submit(member, post(CONFIRM, recent)).andExpect(status().isOk());
        submit(member, post(CONFIRM, legacy)).andExpect(status().isOk());

        mvc.perform(get(HISTORY, 3911).session(member)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].itineraryId").value(recent))
                .andExpect(jsonPath("$.items[1].itineraryId").value(legacy))
                .andExpect(jsonPath("$.items[1].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.items[1].confirmedAt").doesNotExist());
    }

    @Test
    void restrictsHistoryAndDetailToMembersOfTheMatchingActiveBoard() throws Exception {
        long id = createDraft().itineraryId();
        submit(member, post(CONFIRM, id)).andExpect(status().isOk());
        mvc.perform(get(HISTORY, 3911)).andExpect(status().isUnauthorized());
        mvc.perform(get(DETAIL, 3911, id)).andExpect(status().isUnauthorized());
        var outsider = session(3902);
        mvc.perform(get(HISTORY, 3911).session(outsider)).andExpect(status().isForbidden());
        mvc.perform(get(DETAIL, 3911, id).session(outsider)).andExpect(status().isForbidden());

        jdbc.update("""
                INSERT INTO board (board_id, title, start_date, end_date, day_start, day_end, invite_token)
                VALUES (3912, '다른 여행', '2027-01-15', '2027-01-15', '09:00', '18:00', 'other-board')
                """);
        jdbc.update("INSERT INTO member (board_id, user_id, alias) VALUES (3912, 3901, 'M1')");
        mvc.perform(get(HISTORY, 3912).session(member)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(DETAIL, 3912, id).session(member)).andExpect(status().isNotFound());
        jdbc.update("UPDATE board SET deactivated_at = CURRENT_TIMESTAMP WHERE board_id = 3911");
        mvc.perform(get(HISTORY, 3911).session(member)).andExpect(status().isNotFound());
        mvc.perform(get(DETAIL, 3911, id).session(member)).andExpect(status().isNotFound());
    }

    @Test
    void legacyStaleDraftCannotBeConfirmed() throws Exception {
        long id = createDraft().itineraryId();
        jdbc.update("UPDATE itinerary SET status = 'STALE' WHERE itinerary_id = ?", id);
        submit(member, post(CONFIRM, id)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERR_ITINERARY_STALE"));
        assertThat(savedStatus(id)).isEqualTo("STALE");
    }

    @Test
    void requiresCsrfAndMembershipOfTheActiveBoard() throws Exception {
        long id = createDraft().itineraryId();
        mvc.perform(post(CONFIRM, id).session(member)).andExpect(status().isForbidden());
        submit(new MockHttpSession(), post(CONFIRM, id)).andExpect(status().isUnauthorized());
        submit(session(3902), post(CONFIRM, id)).andExpect(status().isForbidden());
        submit(member, post(CONFIRM, "x")).andExpect(status().isBadRequest());
        submit(member, post(CONFIRM, -1)).andExpect(status().isNotFound());
        jdbc.update("UPDATE board SET deactivated_at = CURRENT_TIMESTAMP WHERE board_id = 3911");
        submit(member, post(CONFIRM, id)).andExpect(status().isNotFound());
        assertThat(savedStatus(id)).isEqualTo("DRAFT");
    }

    private ItineraryResponse createDraft() throws Exception {
        var selection = submit(member, post("/api/v1/boards/3911/candidate-sets").content("{\"cardIds\":[3951,3952]}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long setId = json.readTree(selection.getContentAsByteArray()).path("candidateSetId").asLong();
        submit(member, post("/api/v1/candidate-sets/{id}/constraints", setId)).andExpect(status().isCreated());
        var draft = submit(member, post("/api/v1/candidate-sets/{id}/itineraries", setId))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn().getResponse();
        return json.readValue(draft.getContentAsByteArray(), ItineraryResponse.class);
    }

    private String savedStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM itinerary WHERE itinerary_id = ?", String.class, id);
    }

    private ResultActions submit(MockHttpSession session, MockHttpServletRequestBuilder request) throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf").session(session)).andReturn().getResponse();
        var csrf = json.readValue(response.getContentAsByteArray(), CsrfResponse.class);
        return mvc.perform(request.session(session).header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_JSON));
    }

    private static MockHttpSession session(long userId) {
        var session = new MockHttpSession();
        var auth = UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(userId, "일정 검수 계정"), null, List.of());
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(auth));
        return session;
    }
}
