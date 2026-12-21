package com.travelcanvas.backend.controller;

import java.util.List;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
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
                VALUES (3951, 3911, 3921, '쇼핑', 3991, 1, 2)
                """);
    }

    @Test
    void anotherMemberCanConfirmTheSameDraftAfterCardDeletionAndRetry() throws Exception {
        long id = createDraft();
        submit(member, delete("/api/v1/cards/3951")).andExpect(status().isNoContent());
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
    }

    @Test
    void legacyStaleDraftCannotBeConfirmed() throws Exception {
        long id = createDraft();
        jdbc.update("UPDATE itinerary SET status = 'STALE' WHERE itinerary_id = ?", id);
        submit(member, post(CONFIRM, id)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERR_ITINERARY_STALE"));
        assertThat(savedStatus(id)).isEqualTo("STALE");
    }

    @Test
    void requiresCsrfAndMembershipOfTheActiveBoard() throws Exception {
        long id = createDraft();
        mvc.perform(post(CONFIRM, id).session(member)).andExpect(status().isForbidden());
        submit(new MockHttpSession(), post(CONFIRM, id)).andExpect(status().isUnauthorized());
        submit(session(3902), post(CONFIRM, id)).andExpect(status().isForbidden());
        submit(member, post(CONFIRM, "x")).andExpect(status().isBadRequest());
        submit(member, post(CONFIRM, -1)).andExpect(status().isNotFound());
        jdbc.update("UPDATE board SET deactivated_at = CURRENT_TIMESTAMP WHERE board_id = 3911");
        submit(member, post(CONFIRM, id)).andExpect(status().isNotFound());
        assertThat(savedStatus(id)).isEqualTo("DRAFT");
    }

    private long createDraft() throws Exception {
        var selection = submit(member, post("/api/v1/boards/3911/candidate-sets").content("{\"cardIds\":[3951]}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long setId = json.readTree(selection.getContentAsByteArray()).path("candidateSetId").asLong();
        submit(member, post("/api/v1/candidate-sets/{id}/constraints", setId)).andExpect(status().isCreated());
        var draft = submit(member, post("/api/v1/candidate-sets/{id}/itineraries", setId))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn().getResponse();
        return json.readTree(draft.getContentAsByteArray()).path("itineraryId").asLong();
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
