package com.travelcanvas.backend.controller;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "AI_PAID_CALLS_ENABLED=false")
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test-db"})
class ConstraintConcurrencyIntegrationTest {
    private static final String INTERPRET = "/api/v1/candidate-sets/{setId}/constraints";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @MockitoSpyBean private ConstraintModel model;
    private final String providerId = UUID.randomUUID().toString();
    private long userId;
    private Long boardId;
    private long setId;

    @BeforeEach
    void prepare() throws Exception {
        jdbc.update("""
                INSERT INTO user_account (provider, provider_user_id, nickname, onboarded)
                VALUES ('KAKAO', ?, '여행자', TRUE)
                """, providerId);
        userId = jdbc.queryForObject("""
                SELECT user_id FROM user_account WHERE provider = 'KAKAO' AND provider_user_id = ?
                """, Long.class, providerId);
        boardId = createdId(post("/api/v1/boards").content("""
                {"title":"제주","startDate":"2027-01-15","endDate":"2027-01-16","dayStart":"09:00","dayEnd":"21:00"}
                """), "boardId");
        long cardId = createdId(post("/api/v1/boards/{boardId}/cards", boardId).content("""
                {"category":"음식·카페","nameDesc":"성산 흑돼지, 저녁에"}
                """), "cardId");
        setId = createdId(post("/api/v1/boards/{boardId}/candidate-sets", boardId)
                .content("{\"cardIds\":[" + cardId + "]}"), "candidateSetId");
        submit(post(INTERPRET, setId)).andExpect(status().isCreated());
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM ai_call_log WHERE board_id = ?", boardId);
        jdbc.update("DELETE FROM candidate_set WHERE board_id = ?", boardId);
        jdbc.update("DELETE FROM card WHERE board_id = ?", boardId);
        jdbc.update("DELETE FROM board WHERE board_id = ?", boardId);
        jdbc.update("DELETE FROM user_account WHERE provider = 'KAKAO' AND provider_user_id = ?", providerId);
    }

    @Test
    void commitsUserEditWhileModelIsWaitingAndRejectsStaleInterpretation() throws Exception {
        long id = jdbc.queryForObject("""
                SELECT constraint_id FROM constraint_item WHERE candidate_set_id = ? AND type = 'TIME_WINDOW'
                """, Long.class, setId);
        var modelStarted = new CountDownLatch(1);
        var releaseModel = new CountDownLatch(1);
        doAnswer(invocation -> {
            modelStarted.countDown();
            assertThat(releaseModel.await(30, SECONDS)).as("조건 수정 완료 대기").isTrue();
            return invocation.callRealMethod();
        }).when(model).call(anyString(), anyString());

        // 각 요청을 독립된 트랜잭션으로 실행해 모델 호출 중에는 보드 잠금이 풀리는지 확인한다.
        try (var requests = Executors.newFixedThreadPool(2)) {
            var interpretation = requests.submit(() -> submit(post(INTERPRET, setId)));
            try {
                assertThat(modelStarted.await(10, SECONDS)).as("재해석 모델 호출 대기").isTrue();
                var edit = requests.submit(() -> submit(patch("/api/v1/constraints/{id}", id)
                        .content("{\"enabled\":false}")));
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
                """, Long.class, id)).isOne();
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
