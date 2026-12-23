package com.travelcanvas.backend.controller;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"AI_PROVIDER=OPENAI", "AI_PAID_CALLS_ENABLED=false"})
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test-db", "swagger"})
@Transactional
class BenchmarkControllerIntegrationTest {
    private static final String RUNS = "/api/v1/benchmarks/runs";
    @TempDir static Path directory;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    private final MockHttpSession developer = new MockHttpSession();

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("benchmark.directory", directory::toString);
    }

    @BeforeEach
    void auth() {
        jdbc.update("""
                INSERT INTO user_account (user_id, provider, provider_user_id, nickname, onboarded, developer)
                VALUES (1801, 'KAKAO', '18101', '평가자', TRUE, TRUE), (1802, 'KAKAO', '18102', '작성자', TRUE, FALSE)
                """);
        jdbc.update("""
                INSERT INTO board (board_id, title, start_date, end_date, day_start, day_end, invite_token)
                VALUES (1801, '제주', '2027-04-05', '2027-04-06', '09:00', '18:00', 'benchmark-test-board')
                """);
        jdbc.update("INSERT INTO member (member_id, board_id, user_id, alias) VALUES (1801, 1801, 1802, 'M1')");
        var account = new AccountPrincipal(1801, "test");
        var auth = UsernamePasswordAuthenticationToken.authenticated(account, null, List.of());
        developer.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(auth));
    }

    @Test
    void developerCanRunAndReopenAFixedCaseButCannotReadAnotherMembersBoard() throws Exception {
        mvc.perform(get("/api/v1/boards/1801").session(developer)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_BOARD_FORBIDDEN"));
        mvc.perform(get("/api/v1/benchmarks/catalog").session(developer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.liveEnabled").value(false))
                .andExpect(jsonPath("$.model").value("gpt-6.2-sol"))
                .andExpect(jsonPath("$.models.length()").value(1))
                .andExpect(jsonPath("$.models[0].model").value("gpt-6.2-sol"))
                .andExpect(jsonPath("$.models[0].estimatedCost").value(0.034))
                .andExpect(jsonPath("$.promptVersions").isEmpty())
                .andExpect(jsonPath("$.scenarios.length()").value(20));
        var id = UUID.randomUUID();
        var request = """
                {"requestId":"%s","scenarioIds":["dev01"],"repeats":1,"mode":"FIXED",
                 "provider":"OPENAI","estimatedCost":0}
                """.formatted(id);
        mvc.perform(post(RUNS).session(developer).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_CSRF_INVALID"));
        submit(request).andExpect(status().isAccepted()).andExpect(jsonPath("$.runId").value(id.toString()));
        await().pollInSameThread().atMost(15, TimeUnit.SECONDS).untilAsserted(() ->
                mvc.perform(get(RUNS + "/{id}", id).session(developer)).andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("COMPLETED"))
                        .andExpect(jsonPath("$.items[0].detail.cards[0].nameDesc").isString())
                        .andExpect(jsonPath("$.items[0].detail.visits[0].arriveAt").isString())
                        .andExpect(jsonPath("$.items[0].metrics.interpretation_f1").isNumber()));
        submit(request).andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("COMPLETED"));
        mvc.perform(get(RUNS).session(developer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get(RUNS + "/{id}/csv", id).session(developer).accept("text/csv"))
                .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString(id + ".csv")))
                .andExpect(content().string(containsString("interpretation_f1")));
    }

    @Test
    void ordinaryMemberCannotBrowseSubmitOrDownloadEvenWithValidCsrf() throws Exception {
        jdbc.update("UPDATE user_account SET developer = FALSE WHERE user_id = 1801");
        var id = UUID.randomUUID();
        for (String path : List.of("/api/v1/benchmarks/catalog", RUNS, RUNS + "/" + id, RUNS + "/" + id + "/csv")) {
            mvc.perform(get(path).session(developer)).andExpect(status().isForbidden());
        }
        submit("""
                {"requestId":"%s","scenarioIds":["dev01"],"repeats":1,"mode":"FIXED",
                 "provider":"OPENAI","estimatedCost":0}
                """.formatted(id)).andExpect(status().isForbidden());
    }

    @Test
    void rejectsCoercedVersionsAndRepetitionsBeforeCreatingARun() throws Exception {
        for (var fields : List.of("\"mode\":\"FIXED\",\"repeats\":1.5",
                "\"mode\":\"LIVE\",\"repeats\":1,\"promptVersion\":1.9",
                "\"mode\":\"FIXED\",\"repeats\":\"2\"")) {
            var id = UUID.randomUUID();
            submit("""
                    {"requestId":"%s","scenarioIds":["dev01"],"provider":"OPENAI","estimatedCost":0,%s}
                    """.formatted(id, fields)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ERR_INVALID_BENCHMARK"));
            mvc.perform(get(RUNS + "/{id}", id).session(developer)).andExpect(status().isNotFound());
        }
    }

    @Test
    void rejectsAChosenModelOutsideTheProviderOrOnFreeRuns() throws Exception {
        for (var choices : List.of(
                "\"mode\":\"LIVE\",\"promptVersion\":1,\"model\":\"gpt-6.1-sol\",\"estimatedCost\":0.034",
                "\"mode\":\"FIXED\",\"model\":\"gpt-6.2-sol\",\"estimatedCost\":0")) {
            var request = """
                    {"requestId":"%s","scenarioIds":["dev01"],"repeats":1,"provider":"OPENAI",%s}
                    """.formatted(UUID.randomUUID(), choices);
            submit(request).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ERR_INVALID_BENCHMARK"));
        }
    }

    @Test
    void malformedAndUnknownRunsReturnStructuredErrorsEvenForDownloads() throws Exception {
        mvc.perform(get(RUNS)).andExpect(status().isUnauthorized());
        submit("{\"requestId\":\"invalid\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_INVALID_BENCHMARK"));
        mvc.perform(get(RUNS + "/not-a-uuid").session(developer)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_INVALID_BENCHMARK"));
        mvc.perform(get(RUNS + "/{id}/csv", UUID.randomUUID()).session(developer).accept("text/csv"))
                .andExpect(status().isNotFound()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.code").value("ERR_NOT_FOUND"));
    }

    @Test
    void documentsCsrfAndCsvMediaTypesInThePublishedContract() throws Exception {
        String runs = "$.paths['" + RUNS + "']";
        String csv = "$.paths['" + RUNS + "/{id}/csv'].get.responses";
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath(runs + ".post.security[0].csrfToken").isArray())
                .andExpect(jsonPath(runs + ".post.responses['202']").exists())
                .andExpect(jsonPath(runs + ".post.responses['409']").exists())
                .andExpect(jsonPath(csv + "['200'].content['text/csv']").exists())
                .andExpect(jsonPath(csv + "['404'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/ApiError"));
    }

    private ResultActions submit(String body) throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf").session(developer)).andReturn().getResponse();
        var csrf = json.readValue(response.getContentAsByteArray(), CsrfResponse.class);
        return mvc.perform(post(RUNS).session(developer).header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
