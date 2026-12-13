package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.model.dto.auth.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "management.endpoints.web.exposure.include=health,info")
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test-db"})
class LocalAuthIntegrationTest {

    private static final String PASSWORD = "테스트비밀번호가".repeat(3); // 72 UTF-8 bytes

    @Autowired private MockMvc mvc;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BCryptPasswordEncoder passwordEncoder;

    @Test
    void registersAndLogsInWithASessionAndFreshCsrfToken() throws Exception {
        mvc.perform(get("/actuator/info"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ERR_UNAUTHENTICATED"));

        CsrfRequest beforeLogin = csrf(get("/api/v1/auth/csrf"));
        submit(beforeLogin, register("Jeju_Crew", PASSWORD, "  영범  ")).andExpect(status().isCreated());
        mvc.perform(get("/actuator/info").session(beforeLogin.session())).andExpect(status().isUnauthorized());

        var account = jdbc.queryForMap("SELECT login_id, nickname, password_hash FROM user_account WHERE login_id = ?",
                "jeju_crew");
        assertThat(account).containsEntry("login_id", "jeju_crew").containsEntry("nickname", "영범");
        assertThat(passwordEncoder.matches(PASSWORD, (String) account.get("password_hash"))).isTrue();

        String beforeLoginId = beforeLogin.session().getId();
        submit(beforeLogin, login("JEJU_CREW", PASSWORD)).andExpect(status().isNoContent());
        assertThat(beforeLogin.session().getId()).isNotEqualTo(beforeLoginId);
        assertThat(jdbc.queryForMap("SELECT last_login_at FROM user_account WHERE login_id = ?", "jeju_crew"))
                .hasEntrySatisfying("last_login_at", value -> assertThat(value).isNotNull());
        mvc.perform(get("/actuator/info").session(beforeLogin.session())).andExpect(status().isOk());
        mvc.perform(get("/api/v1/me").session(beforeLogin.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("LOCAL"))
                .andExpect(jsonPath("$.loginId").value("jeju_crew"))
                .andExpect(jsonPath("$.onboarded").value(true));
        mvc.perform(get("/v3/api-docs").session(beforeLogin.session())).andExpect(status().isNotFound());

        submit(beforeLogin, post("/api/v1/logout"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_CSRF_INVALID"));
        CsrfRequest afterLogin = csrf(get("/api/v1/auth/csrf").session(beforeLogin.session()));
        submit(afterLogin, post("/api/v1/logout")).andExpect(status().isNoContent());
        assertThat(afterLogin.session().isInvalid()).isTrue();
        mvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());

        CsrfRequest afterLogout = csrf(get("/api/v1/auth/csrf"));
        submit(afterLogout, login("jeju_crew", PASSWORD)).andExpect(status().isNoContent());
    }

    @Test
    void validatesSignupFieldsAndRejectsCaseInsensitiveDuplicates() throws Exception {
        CsrfRequest csrf = csrf(get("/api/v1/auth/csrf"));
        submit(csrf, register("bad-id", PASSWORD, "영범"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_INVALID_ACCOUNT_INPUT"))
                .andExpect(jsonPath("$.field").value("loginId"));
        submit(csrf, register("new_crew", "short", "영범"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("password"));
        submit(csrf, register("new_crew", PASSWORD + "a", "영범"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("password"));
        submit(csrf, register("new_crew", PASSWORD, "  "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_INVALID_NICKNAME"))
                .andExpect(jsonPath("$.field").value("nickname"));
        submit(csrf, post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_INVALID_ACCOUNT_INPUT"));

        submit(csrf, register("new_crew", PASSWORD, "영범")).andExpect(status().isCreated());
        submit(csrf, register("NEW_CREW", PASSWORD, "다른 사용자"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERR_LOGIN_ID_TAKEN"));
    }

    @Test
    void rejectsMissingCsrfAndReturnsOneErrorForInvalidCredentials() throws Exception {
        mvc.perform(register("inactive_crew", PASSWORD, "영범"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_CSRF_INVALID"));
        mvc.perform(login("inactive_crew", PASSWORD)).andExpect(status().isForbidden());

        CsrfRequest csrf = csrf(get("/api/v1/auth/csrf"));
        submit(csrf, register("inactive_crew", PASSWORD, "영범")).andExpect(status().isCreated());
        String invalidCredentials = submit(csrf, login("inactive_crew", "a wrong password"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ERR_INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString();
        assertInvalidCredentials(csrf, "inactive_crew", PASSWORD + "a", invalidCredentials);
        assertInvalidCredentials(csrf, "unknown_crew", PASSWORD, invalidCredentials);
        submit(csrf, post("/api/v1/auth/login").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .queryParam("loginId", "inactive_crew").queryParam("password", PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ERR_INVALID_CREDENTIALS"));

        jdbc.update("UPDATE user_account SET deleted_at = CURRENT_TIMESTAMP, password_hash = NULL WHERE login_id = ?",
                "inactive_crew");
        assertInvalidCredentials(csrf, "inactive_crew", PASSWORD, invalidCredentials);
        submit(csrf, register("INACTIVE_CREW", PASSWORD, "영범")).andExpect(status().isConflict());
    }

    private void assertInvalidCredentials(CsrfRequest csrf, String loginId, String password, String expected)
            throws Exception {
        String error = submit(csrf, login(loginId, password)).andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        assertThat(error).isEqualTo(expected);
    }

    private MockHttpServletRequestBuilder register(String loginId, String password, String nickname) {
        var request = RegisterRequest.builder()
                .loginId(loginId)
                .password(password)
                .nickname(nickname)
                .build();
        return post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsBytes(request));
    }

    private MockHttpServletRequestBuilder login(String loginId, String password) {
        return post("/api/v1/auth/login").formField("loginId", loginId).formField("password", password);
    }

    private CsrfRequest csrf(RequestBuilder request) throws Exception {
        var result = mvc.perform(request).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn();
        var body = jsonMapper.readTree(result.getResponse().getContentAsByteArray());
        return new CsrfRequest((MockHttpSession) result.getRequest().getSession(false),
                body.get("headerName").asString(), body.get("token").asString());
    }

    private ResultActions submit(CsrfRequest csrf, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.session(csrf.session())
                .header(csrf.headerName(), csrf.token())
                .with(servletRequest -> {
                    servletRequest.setRequestedSessionId(csrf.session().getId());
                    servletRequest.setRequestedSessionIdValid(true);
                    return servletRequest;
                }));
    }

    private record CsrfRequest(MockHttpSession session, String headerName, String token) {
    }
}
