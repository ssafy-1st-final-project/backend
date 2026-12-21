package com.travelcanvas.backend.controller;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.planner.ItineraryPlanner;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"AI_PAID_CALLS_ENABLED=false", "AI_BUDGET_USD=15"})
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test-db"})
class ConstraintConcurrencyIntegrationTest {
    private static final String INTERPRET = "/api/v1/candidate-sets/{setId}/constraints";
    private static final String PLAN = "/api/v1/candidate-sets/{setId}/itineraries";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @MockitoBean private ConstraintModel model;
    @MockitoSpyBean private ItineraryPlanner planner;
    private final String providerId = UUID.randomUUID().toString();
    private long userId;
    private Long placeId;
    private Long boardId;
    private long cardId;
    private long setId;
    private long windowId;

    @BeforeEach
    void prepare() throws Exception {
        jdbc.update("""
                INSERT INTO user_account (provider, provider_user_id, nickname, onboarded)
                VALUES ('KAKAO', ?, '여행자', TRUE)
                """, providerId);
        userId = jdbc.queryForObject("""
                SELECT user_id FROM user_account WHERE provider = 'KAKAO' AND provider_user_id = ?
                """, Long.class, providerId);
        // 숙소와 같은 장소의 식당으로 이동시간 조회 없이 실제 방문 조건을 검사한다.
        jdbc.update("""
                INSERT INTO place (source, external_id, name, lat, lng)
                VALUES ('TEST', ?, '성산 숙소', 33.45, 126.91)
                """, "race-" + userId);
        placeId = jdbc.queryForObject("SELECT place_id FROM place WHERE source = 'TEST' AND external_id = ?",
                Long.class, "race-" + userId);
        boardId = createdId(post("/api/v1/boards").content("""
                {"title":"제주","startDate":"2027-01-15","endDate":"2027-01-16",
                 "dayStart":"09:00","dayEnd":"21:00","lodgingPlaceId":%d}
                """.formatted(placeId)), "boardId");
        cardId = createdId(post("/api/v1/boards/{boardId}/cards", boardId).content("""
                {"category":"음식·카페","nameDesc":"성산 흑돼지, 저녁에 1시간","placeId":%d}
                """.formatted(placeId)), "cardId");
        setId = createdId(post("/api/v1/boards/{boardId}/candidate-sets", boardId)
                .content("{\"cardIds\":[" + cardId + "]}"), "candidateSetId");
        when(model.name()).thenReturn("test-model");
        when(model.call(anyString(), anyString())).thenReturn(dinnerResponse());
        submit(post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("AI"));
        windowId = jdbc.queryForObject("""
                SELECT constraint_id FROM constraint_item WHERE candidate_set_id = ? AND type = 'TIME_WINDOW'
                """, Long.class, setId);
    }

    private ConstraintModel.Answer dinnerResponse() {
        return new ConstraintModel.Answer("""
                {"constraints":[
                  {"cardId":%d,"type":"TIME_WINDOW","params":{"start":"17:00","end":"21:00"},"sourceSpan":"저녁에"},
                  {"cardId":%d,"type":"DURATION","params":{"minutes":60},"sourceSpan":"1시간"}
                ]}
                """.formatted(cardId, cardId), 100, 50);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM ai_call_log WHERE board_id = ?", boardId);
        jdbc.update("DELETE FROM candidate_set WHERE board_id = ?", boardId);
        jdbc.update("DELETE FROM card WHERE board_id = ?", boardId);
        jdbc.update("DELETE FROM board WHERE board_id = ?", boardId);
        jdbc.update("DELETE FROM place WHERE place_id = ?", placeId);
        jdbc.update("DELETE FROM user_account WHERE provider = 'KAKAO' AND provider_user_id = ?", providerId);
    }

    @Test
    void userEditDuringPlanningInvalidatesTheWholeDraft() throws Exception {
        assertStaleAfterConcurrentEdit();
    }

    @Test
    void userEditDuringPlanningTakesPrecedenceOverOutdatedConflict() throws Exception {
        // 60분 체류 조건과 충돌하는 시간대를 다른 세션에서 해제한다.
        submit(patch("/api/v1/constraints/{id}", windowId).content("""
                {"params":{"start":"17:00","end":"17:10"}}
                """)).andExpect(status().isOk());
        submit(post(PLAN, setId)).andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("ERR_NO_FEASIBLE_PLAN"));

        assertStaleAfterConcurrentEdit();
    }

    @Test
    void deletingTheBoardDuringPlanningPreventsDraftStorage() throws Exception {
        deleteDuringPlanning(delete("/api/v1/boards/{id}", boardId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_NOT_FOUND"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM itinerary WHERE candidate_set_id = ?",
                Long.class, setId)).isZero();
    }

    @Test
    void deletingTheSourceDuringPlanningStillSavesTheSelectedVisit() throws Exception {
        deleteDuringPlanning(delete("/api/v1/cards/{id}", cardId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.days[*].stops[*].cardSnapshot.displayName", contains("성산 흑돼지, 저녁에 1시간")))
                .andExpect(jsonPath("$.days[*].stops[*].arriveAt", contains("17:00")))
                .andExpect(jsonPath("$.days[*].stops[*].departAt", contains("18:00")));
        assertThat(jdbc.queryForObject("""
                SELECT s.card_id FROM itinerary i JOIN itinerary_stop s ON s.itinerary_id = i.itinerary_id
                WHERE i.candidate_set_id = ?
                """, Long.class, setId)).isEqualTo(cardId);
    }

    private ResultActions deleteDuringPlanning(MockHttpServletRequestBuilder request) throws Exception {
        doAnswer(invocation -> {
            try (var edits = Executors.newSingleThreadExecutor()) {
                edits.submit(() -> submit(request)).get(10, SECONDS).andExpect(status().isNoContent());
            }
            return invocation.callRealMethod();
        }).when(planner).plan(any(PlanningInput.class));

        var response = submit(post(PLAN, setId));
        verify(planner).plan(any(PlanningInput.class));
        return response;
    }

    @Test
    void traceChangeDuringPlanningDoesNotInvalidateTheDraft() throws Exception {
        doAnswer(invocation -> {
            assertThat(jdbc.update("UPDATE candidate_set SET trace_id = ?, span_id = ? WHERE candidate_set_id = ?",
                    "a".repeat(32), "b".repeat(16), setId)).isOne();
            return invocation.callRealMethod();
        }).when(planner).plan(any(PlanningInput.class));

        submit(post(PLAN, setId)).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"));
        verify(planner).plan(any(PlanningInput.class));
    }

    private void assertStaleAfterConcurrentEdit() throws Exception {
        // 입력을 읽은 뒤 다른 스레드와 세션에서 수정을 커밋하고, 기존 입력으로 솔버를 실행한다.
        doAnswer(invocation -> {
            try (var edits = Executors.newSingleThreadExecutor()) {
                edits.submit(this::disableTimeWindow).get(10, SECONDS).andExpect(status().isOk());
            }
            return invocation.callRealMethod();
        }).when(planner).plan(any(PlanningInput.class));

        submit(post(PLAN, setId)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERR_ITINERARY_STALE"))
                .andExpect(jsonPath("$.constraintIds").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM itinerary WHERE candidate_set_id = ?",
                Long.class, setId)).isZero();
    }

    @Test
    void editingTheSourceWhileTheModelIsWaitingKeepsTheSelectedTextAndPlace() throws Exception {
        doAnswer(invocation -> {
            try (var edits = Executors.newSingleThreadExecutor()) {
                edits.submit(() -> submit(patch("/api/v1/cards/{id}", cardId).content("""
                        {"version":0,"category":"쇼핑","nameDesc":"다른 장소","placeId":null}
                        """))).get(10, SECONDS).andExpect(status().isOk());
            }
            return dinnerResponse();
        }).when(model).call(anyString(), anyString());

        submit(post(INTERPRET, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.missingLocationCardIds").isEmpty())
                .andExpect(jsonPath("$.constraints[?(@.type == 'TIME_WINDOW')].sourceSpan", contains("저녁에")));
        submit(post(PLAN, setId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.days[*].stops[*].cardSnapshot.category", contains("음식·카페")))
                .andExpect(jsonPath("$.days[*].stops[*].cardSnapshot.placeName", contains("성산 숙소")));
    }

    @Test
    void commitsUserEditWhileModelIsWaitingAndRejectsStaleInterpretation() throws Exception {
        var modelStarted = new CountDownLatch(1);
        var releaseModel = new CountDownLatch(1);
        doAnswer(invocation -> {
            modelStarted.countDown();
            assertThat(releaseModel.await(30, SECONDS)).as("조건 수정 완료 대기").isTrue();
            return dinnerResponse();
        }).when(model).call(anyString(), anyString());

        // 각 요청을 독립된 트랜잭션으로 실행해 모델 호출 중에는 보드 잠금이 풀리는지 확인한다.
        try (var requests = Executors.newFixedThreadPool(2)) {
            var interpretation = requests.submit(() -> submit(post(INTERPRET, setId)));
            try {
                assertThat(modelStarted.await(10, SECONDS)).as("재해석 모델 호출 대기").isTrue();
                var edit = requests.submit(this::disableTimeWindow);
                edit.get(10, SECONDS).andExpect(status().isOk())
                        .andExpect(jsonPath("$.origin").value("USER"));
            } finally {
                releaseModel.countDown();
            }
            interpretation.get(10, SECONDS).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ERR_CANDIDATE_SET_STALE"));
        }
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM constraint_item WHERE constraint_id = ? AND origin = 'USER' AND enabled = FALSE
                """, Long.class, windowId)).isOne();
    }

    private ResultActions disableTimeWindow() throws Exception {
        return submit(patch("/api/v1/constraints/{id}", windowId).content("{\"enabled\":false}"));
    }

    private long createdId(MockHttpServletRequestBuilder request, String field) throws Exception {
        var response = submit(request).andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).get(field).asLong();
    }

    private ResultActions submit(MockHttpServletRequestBuilder request) throws Exception {
        var session = new MockHttpSession();
        var auth = UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(userId, "여행자"), null, List.of());
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(auth));
        var csrf = mvc.perform(get("/api/v1/auth/csrf").session(session)).andReturn().getResponse();
        var token = json.readValue(csrf.getContentAsByteArray(), CsrfResponse.class);
        return mvc.perform(request.session(session).header(token.headerName(), token.token())
                .contentType(MediaType.APPLICATION_JSON));
    }
}
