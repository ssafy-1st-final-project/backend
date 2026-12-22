package com.travelcanvas.backend.controller;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.config.InMemoryTracingConfig;
import com.travelcanvas.backend.exception.PlanConflictResponse;
import com.travelcanvas.backend.model.dao.ConstraintMapper;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Item;
import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.service.constraint.Condition;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.itinerary.TravelTimeProvider;
import com.travelcanvas.backend.model.service.itinerary.TravelTimeProvider.Matrix;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static io.opentelemetry.api.common.AttributeKey.longKey;
import static io.opentelemetry.api.common.AttributeKey.stringKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"AI_PAID_CALLS_ENABLED=false", "AI_BUDGET_USD=15"})
@AutoConfigureMockMvc
@Import(InMemoryTracingConfig.class)
@ActiveProfiles({"local", "test-db"})
@Transactional
class ItineraryIntegrationTest {
    private static final String PLAN = "/api/v1/candidate-sets/{setId}/itineraries";
    private static final String INTERPRET = "/api/v1/candidate-sets/{setId}/constraints";
    private static final String REQUIRED_VISIT = "/api/v1/candidate-sets/{setId}/candidates/{cardId}/required-visit";
    private static final String METADATA = "langfuse.observation.metadata.";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private ConstraintMapper constraints;
    @Autowired private InMemorySpanExporter spans;
    @MockitoBean private ConstraintModel model;
    @MockitoBean private TravelTimeProvider routing;
    private final MockHttpSession member = session(901);

    @AfterTransaction
    void removeCommittedCosts() {
        jdbc.update("DELETE FROM ai_call_log WHERE board_id = 911 AND model = 'test-model'");
    }

    @BeforeEach
    void prepare() {
        spans.reset();
        jdbc.update("""
                INSERT INTO user_account (user_id, provider, provider_user_id, nickname, onboarded)
                VALUES (901, 'KAKAO', '91001', '일행', TRUE), (902, 'KAKAO', '91002', '다른 회원', TRUE)
                """);
        jdbc.update("""
                INSERT INTO board (board_id, title, start_date, end_date, day_start, day_end, invite_token)
                VALUES (911, '제주', '2027-01-15', '2027-01-17', '09:00', '21:00', 'itinerary-board')
                """);
        jdbc.update("INSERT INTO member (member_id, board_id, user_id, alias) VALUES (921, 911, 901, 'M1')");
        var minutes = new HashMap<Long, Integer>();
        minutes.put(1000L, 5);
        for (int i = 1; i <= 30; i++) {
            minutes.put(1000L + i, 5);
            jdbc.update("INSERT INTO place (place_id, external_id, name, lat, lng) VALUES (?, ?, ?, ?, ?)",
                    1000 + i, "trip-" + i, "장소" + i, 33.5 + i * .001, 126.51);
            jdbc.update("""
                    INSERT INTO card (card_id, board_id, author_member_id, category, place_id, pos_x, pos_y)
                    VALUES (?, 911, 921, '쇼핑', ?, 1, 2)
                    """, 2000 + i, 1000 + i);
        }
        var matrix = new HashMap<Long, Map<Long, Integer>>();
        minutes.keySet().forEach(id -> matrix.put(id, minutes));
        when(routing.resolve(isNull(), anyList())).thenReturn(Optional.of(new Matrix(1000L, matrix, true)));
    }

    @Test
    void offersDayAlternativesForReviewInsteadOfRequiringBothDays() throws Exception {
        jdbc.update("UPDATE card SET name_desc = '1일차 또는 2일차, 30분' WHERE card_id = 2001");
        modelReturns(new Condition("UNSUPPORTED", 2001, Map.of(), "1일차 또는 2일차"),
                new Condition("DURATION", 2001, Map.of("minutes", 30), "30분"));
        long set = select(1);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.constraints[?(@.type == 'DAY_PIN')]").isEmpty())
                .andExpect(jsonPath("$.constraints[?(@.type == 'UNSUPPORTED')].enabled", contains(false)))
                .andExpect(jsonPath("$.constraints[?(@.type == 'DURATION')].params.minutes", contains(30)));
        var result = plan(set);
        assertThat(result.path("exclusions").size()).isZero();
    }

    @Test
    void userCanChangeRequiredVisitPriorityWithoutCallingTheModelAgain() throws Exception {
        jdbc.update("UPDATE board SET lodging_place_id = 1001, end_date = start_date, day_end = '10:00' "
                + "WHERE board_id = 911");
        jdbc.update("UPDATE card SET place_id = 1001 WHERE card_id IN (2001, 2002)");
        jdbc.update("UPDATE card SET name_desc = '꼭 방문' WHERE card_id = 2001");
        modelReturns(new Condition("MUST_VISIT", 2001, Map.of(), "꼭"));
        long set = select(2);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        assertThat(plan(set).at("/days/0/stops/0/cardId").asLong()).isEqualTo(2001);

        submit(member, patch(REQUIRED_VISIT, set, 2003).content("{\"enabled\":true}"))
                .andExpect(status().isNotFound());
        submit(member, patch(REQUIRED_VISIT, set, 2001).content("{\"enabled\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sourceSpan").value("꼭"))
                .andExpect(jsonPath("$.enabled").value(false));
        for (int i = 0; i < 2; i++) {
            submit(member, patch(REQUIRED_VISIT, set, 2002).content("{\"enabled\":true}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.origin").value("USER"))
                    .andExpect(jsonPath("$.enabled").value(true));
        }
        assertThat(constraints.conditions(set).stream().filter(item -> item.cardId() == 2002
                && "MUST_VISIT".equals(item.type())).toList()).hasSize(1);
        assertThat(plan(set).at("/days/0/stops/0/cardId").asLong()).isEqualTo(2002);
        verify(model, times(1)).call(anyString(), anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"저녁식사", "저녁 식사"})
    void schedulesTheProposedDinnerSlot(String text) throws Exception {
        modelReturns(new Condition("MEAL_SLOT", 2001, Map.of("slot", "DINNER"), text));
        assertFirstArrival(text, "17:00");
    }

    @ParameterizedTest
    @CsvSource({"오전 말고 오후에,오후에,12:00,17:00", "오후 2시부터 4시까지,오후 2시부터 4시까지,14:00,16:00"})
    void schedulesTheProposedWindow(String text, String span, String start, String end) throws Exception {
        modelReturns(new Condition("TIME_WINDOW", 2001, Map.of("start", start, "end", end), span));
        assertFirstArrival(text, start);
    }

    private void assertFirstArrival(String text, String expected) throws Exception {
        jdbc.update("UPDATE card SET name_desc = ? WHERE card_id = 2001", text);
        jdbc.update("UPDATE board SET end_date = start_date WHERE board_id = 911");
        long set = select(1);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("AI"));
        assertThat(plan(set).at("/days/0/stops/0/arriveAt").asString()).isEqualTo(expected);
    }

    @Test
    void usesThePlacesWeeklyHoursAndDateSpecificClosure() throws Exception {
        jdbc.update("UPDATE board SET end_date = start_date WHERE board_id = 911");
        jdbc.update("""
                UPDATE place SET opening_hours_json = JSON_OBJECT(
                    'FRIDAY', JSON_ARRAY(JSON_OBJECT('start', '14:00', 'end', '16:00')))
                WHERE place_id = 1001
                """);
        jdbc.update("""
                UPDATE place SET opening_hours_json = JSON_OBJECT(
                    'FRIDAY', JSON_ARRAY(JSON_OBJECT('start', '09:00', 'end', '16:00')),
                    '2027-01-15', JSON_ARRAY())
                WHERE place_id = 1002
                """);
        long set = select(2);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());

        var result = plan(set);
        assertThat(result.at("/days/0/stops/0/cardId").asLong()).isEqualTo(2001);
        assertThat(result.at("/days/0/stops/0/arriveAt").asString()).isEqualTo("14:00");
        assertThat(result.at("/exclusions/0/cardId").asLong()).isEqualTo(2002);
        assertThat(result.at("/exclusions/0/reasonCode").asString()).isEqualTo("CLOSED");
        assertThat(result.path("unverifiedHoursCardIds").size()).isZero();
    }

    @Test
    void deletingASourceKeepsDraftsAndConfirmedVisitsAndAllowsReplanning() throws Exception {
        long affected = select(2);
        long other = select(1);
        submit(member, post(INTERPRET, affected)).andExpect(status().isCreated());
        submit(member, post(INTERPRET, other)).andExpect(status().isCreated());
        long confirmed = plan(affected).path("itineraryId").asLong();
        jdbc.update("UPDATE itinerary SET status = 'CONFIRMED' WHERE itinerary_id = ?", confirmed);
        long draft = plan(affected).path("itineraryId").asLong();
        long unrelated = plan(other).path("itineraryId").asLong();

        submit(member, delete("/api/v1/cards/2002")).andExpect(status().isNoContent());

        assertThat(jdbc.queryForList("""
                SELECT status FROM itinerary WHERE itinerary_id IN (?, ?, ?) ORDER BY itinerary_id
                """, String.class, confirmed, draft, unrelated)).containsExactly("CONFIRMED", "DRAFT", "DRAFT");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM itinerary_stop WHERE itinerary_id IN (?, ?) AND card_id = 2002
                AND card_snapshot_json IS NOT NULL
                """, Long.class, confirmed, draft)).isEqualTo(2);
        submit(member, post(PLAN, affected)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.days[*].stops[?(@.cardId == 2002)].cardSnapshot.placeName", contains("장소2")));
    }

    @Test
    void plansWithTheSelectedLocationAndNameEvenIfBothSourcesChange() throws Exception {
        jdbc.update("UPDATE board SET end_date = start_date WHERE board_id = 911");
        long set = select(1);
        submit(member, patch("/api/v1/cards/2001").content("""
                {"version":0,"category":"체험","placeId":1002,"nameDesc":"새 설명"}
                """)).andExpect(status().isOk());
        jdbc.update("""
                UPDATE place SET name = '바뀐 장소명', opening_hours_json = JSON_OBJECT(
                    'FRIDAY', JSON_ARRAY(JSON_OBJECT('start', '14:00', 'end', '16:00')))
                WHERE place_id = 1001
                """);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.reason").value("NO_TEXT"))
                .andExpect(jsonPath("$.constraints[0].params.minutes").value(45));

        var stop = plan(set).at("/days/0/stops/0");
        verify(routing).resolve(null, List.of(1001L));
        assertThat(stop.path("cardId").asLong()).isEqualTo(2001L);
        assertThat(stop.path("arriveAt").asString()).isEqualTo("14:00");
        assertThat(stop.at("/cardSnapshot/category").asString()).isEqualTo("쇼핑");
        assertThat(stop.at("/cardSnapshot/displayName").asString()).isEqualTo("장소1");
        assertThat(stop.at("/cardSnapshot/placeName").asString()).isEqualTo("장소1");
    }

    @Test
    void persistsEveryCandidateIncludingMissingLocationAndHonorsEdits() throws Exception {
        jdbc.update("UPDATE card SET place_id = NULL WHERE card_id = 2006");
        jdbc.update("UPDATE card SET name_desc = '첫날 오전에 2시간' WHERE card_id = 2001");
        modelReturns(new Condition("DAY_PIN", 2001, Map.of("day", 1), "첫날"),
                new Condition("TIME_WINDOW", 2001, Map.of("start", "09:00", "end", "12:00"), "오전에"),
                new Condition("DURATION", 2001, Map.of("minutes", 120), "2시간"));
        long set = select(6);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        long window = jdbc.queryForObject("""
                SELECT constraint_id FROM constraint_item WHERE candidate_set_id = ? AND type = 'TIME_WINDOW'
                """, Long.class, set);
        submit(member, patch("/api/v1/constraints/{id}", window)
                .content("""
                        {"params":{"start":"12:30","end":"14:30"}}
                        """)).andExpect(status().isOk());
        var result = plan(set);
        assertThat(result.path("status").asString()).isEqualTo("DRAFT");
        assertThat(result.path("approximateTravel").asBoolean()).isTrue();
        assertThat(result.path("unverifiedHoursCardIds").size()).isEqualTo(5);
        var ids = new HashSet<Long>();
        for (var day : result.path("days")) {
            for (var stop : day.path("stops")) {
                long id = stop.path("cardId").asLong();
                assertThat(ids.add(id)).isTrue();
                if (id == 2001) {
                    assertThat(day.path("dayNo").asInt()).isEqualTo(1);
                    assertThat(stop.path("arriveAt").asString()).isEqualTo("12:30");
                    assertThat(stop.path("departAt").asString()).isEqualTo("14:30");
                }
            }
        }
        assertThat(ids).containsExactlyInAnyOrder(2001L, 2002L, 2003L, 2004L, 2005L);
        var itinerary = span("itinerary");
        var solver = span("solver");
        assertThat(itinerary.getParentSpanId()).isEqualTo(span("plan").getSpanId());
        assertThat(solver.getParentSpanId()).isEqualTo(itinerary.getSpanId());
        assertThat(itinerary.getAttributes().get(stringKey(METADATA + "outcome"))).isEqualTo("SUCCESS");
        var attributes = solver.getAttributes();
        assertThat(attributes.get(stringKey(METADATA + "outcome"))).isEqualTo("SUCCESS");
        assertThat(attributes.get(longKey(METADATA + "candidate_count"))).isEqualTo(6L);
        assertThat(attributes.get(longKey(METADATA + "day_count"))).isEqualTo(3L);
        assertThat(attributes.get(longKey(METADATA + "active_constraint_count"))).isEqualTo(3L);
        assertThat(attributes.get(longKey(METADATA + "visited_count"))).isEqualTo(5L);
        assertThat(attributes.get(longKey(METADATA + "excluded_count"))).isEqualTo(1L);
        assertThat(attributes.get(longKey(METADATA + "excluded_no_location_count"))).isEqualTo(1L);
        assertThat(attributes.get(longKey(METADATA + "excluded_closed_count"))).isZero();
        assertThat(attributes.toString()).doesNotContain("첫날", "장소", "cardId", "constraintId");
        var id = result.path("itineraryId").asLong();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM itinerary_day WHERE itinerary_id = ?",
                Long.class, id)).isEqualTo(3);
        var unverified = jdbc.queryForObject("SELECT unverified_hours_json FROM itinerary WHERE itinerary_id = ?",
                String.class, id);
        assertThat(json.readTree(unverified)).isEqualTo(result.path("unverifiedHoursCardIds"));
        assertThat(result.path("exclusions").size()).isOne();
        var excluded = result.path("exclusions").get(0);
        assertThat(excluded.path("reasonCode").asString()).isEqualTo("NO_LOCATION");
        assertThat(excluded.path("cardId").asLong()).isEqualTo(2006);
        assertThat(jdbc.queryForObject("SELECT template_text FROM itinerary_exclusion WHERE itinerary_id = ?",
                String.class, id)).isEqualTo(excluded.path("text").asString()).isNotBlank();
        var snapshot = jdbc.queryForObject("""
                SELECT card_snapshot_json FROM itinerary_stop WHERE itinerary_id = ? AND card_id = 2001
                """, String.class, id);
        assertThat(json.readTree(snapshot).path("displayName").asString()).isEqualTo("첫날 오전에 2시간");
        assertThat(plan(set).path("itineraryId").asLong()).isNotEqualTo(id);
    }

    @Test
    void rejectsConflictsUntilDisabledAndUsesOnlyAvailableForecasts() throws Exception {
        jdbc.update("UPDATE card SET name_desc = '오전에 저녁에 비 오면' WHERE card_id = 2001");
        modelReturns(new Condition("TIME_WINDOW", 2001, Map.of("start", "09:00", "end", "12:00"), "오전에"),
                new Condition("TIME_WINDOW", 2001, Map.of("start", "17:00", "end", "21:00"), "저녁에"),
                new Condition("WEATHER", 2001, Map.of("weather", "RAIN"), "비 오면"));
        long set = select(1);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        var response = submit(member, post(PLAN, set)).andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("ERR_NO_FEASIBLE_PLAN"))
                .andExpect(jsonPath("$.constraintIds.length()").value(2)).andReturn().getResponse();
        assertFailure(span("solver"), "NO_FEASIBLE_PLAN");
        assertFailure(span("itinerary"), "NO_FEASIBLE_PLAN");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM itinerary WHERE candidate_set_id = ?",
                Long.class, set)).isZero();
        for (var id : json.readTree(response.getContentAsByteArray()).path("constraintIds")) {
            submit(member, patch("/api/v1/constraints/{id}", id.asLong()).content("{\"enabled\":false}"))
                    .andExpect(status().isOk());
        }
        assertThat(plan(set).path("exclusions").get(0).path("reasonCode").asString()).isEqualTo("WEATHER_UNKNOWN");
        jdbc.update("INSERT INTO board_forecast (board_id, forecast_date, weather) VALUES (911,'2027-01-16','RAIN')");
        assertThat(plan(set).path("days").get(1).path("stops").size()).isOne();
    }

    @Test
    void rejectsTwoFullVisitsInOneHourWithoutAnOrderAndDoesNotSaveADraft() throws Exception {
        jdbc.update("UPDATE board SET lodging_place_id = 1001, end_date = start_date WHERE board_id = 911");
        jdbc.update("UPDATE card SET place_id = 1001, name_desc = '09:00~10:00, 체류 1시간' WHERE card_id IN (2001, 2002)");
        var window = Map.<String, Object>of("start", "09:00", "end", "10:00");
        modelReturns(new Condition("TIME_WINDOW", 2001, window, "09:00~10:00"),
                new Condition("DURATION", 2001, Map.of("minutes", 60), "1시간"),
                new Condition("TIME_WINDOW", 2002, window, "09:00~10:00"),
                new Condition("DURATION", 2002, Map.of("minutes", 60), "1시간"));
        long set = select(2);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        assertPlanConflict(set, 4);
        verifyNoInteractions(routing);
    }

    @Test
    void rejectsReversedDatesAcrossAnUnpinnedStopWithBothOrderIds() throws Exception {
        long set = select(3);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        assertOrderConflict(set,
                new Item(null, 2001, "DAY_PIN", "{\"day\":2}", "둘째 날", "LLM", true),
                new Item(null, 2003, "DAY_PIN", "{\"day\":1}", "첫날", "LLM", true),
                new Item(null, 2001, "ORDER", "{\"afterCardId\":2002}", "장소1 다음 장소2", "LLM", true),
                new Item(null, 2002, "ORDER", "{\"afterCardId\":2003}", "장소2 다음 장소3", "LLM", true));
    }

    @Test
    void rejectsReversedVisitWindowsWithoutBlamingCategoryDurations() throws Exception {
        jdbc.update("UPDATE board SET end_date = start_date WHERE board_id = 911");
        long set = select(2);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        assertOrderConflict(set,
                new Item(null, 2001, "TIME_WINDOW", "{\"start\":\"10:00\",\"end\":\"11:00\"}", "10~11시", "LLM", true),
                new Item(null, 2002, "TIME_WINDOW", "{\"start\":\"09:00\",\"end\":\"10:00\"}", "9~10시", "LLM", true),
                new Item(null, 2001, "ORDER", "{\"afterCardId\":2002}", "장소1 다음 장소2", "LLM", true));
    }

    @Test
    void categoryDurationKeepsVisitsRealisticWithoutCreatingAnOrderConflict() throws Exception {
        jdbc.update("UPDATE board SET end_date = start_date WHERE board_id = 911");
        long set = select(2);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        constraints.insertConditions(set, List.of(
                new Item(null, 2001, "TIME_WINDOW", "{\"start\":\"10:00\",\"end\":\"11:00\"}", "10~11시", "LLM", true),
                new Item(null, 2002, "TIME_WINDOW", "{\"start\":\"09:30\",\"end\":\"10:30\"}", "오전", "LLM", true),
                new Item(null, 2001, "ORDER", "{\"afterCardId\":2002}", "장소1 다음 장소2", "LLM", true)));

        var result = plan(set);
        assertThat(result.path("days").get(0).path("stops").size()).isOne();
        assertThat(result.path("exclusions").size()).isOne();
    }

    private void assertOrderConflict(long set, Item... conditions) throws Exception {
        constraints.insertConditions(set, List.of(conditions));
        assertPlanConflict(set, conditions.length);
    }

    private void assertPlanConflict(long set, int count) throws Exception {
        var conflict = constraints.conditions(set).stream().filter(item -> "LLM".equals(item.origin()))
                .map(Item::constraintId).toList();

        var response = submit(member, post(PLAN, set)).andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("ERR_NO_FEASIBLE_PLAN")).andReturn().getResponse();
        var error = json.readValue(response.getContentAsByteArray(), PlanConflictResponse.class);
        assertThat(error.constraintIds()).hasSize(count).containsExactlyElementsOf(conflict);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM itinerary WHERE candidate_set_id = ?",
                Long.class, set)).isZero();
    }

    @Test
    void roundsActivityInwardAndKeepsEmptyDaysForSubMinutePeriods() throws Exception {
        jdbc.update("""
                UPDATE board SET lodging_place_id = 1001, end_date = start_date,
                                 day_start = '09:00:01', day_end = '09:46:59' WHERE board_id = 911
                """);
        long set = select(1);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        var stop = plan(set).path("days").get(0).path("stops").get(0);
        assertThat(stop.path("arriveAt").asString()).isEqualTo("09:01");
        assertThat(stop.path("departAt").asString()).isEqualTo("09:46");

        jdbc.update("UPDATE board SET day_end = '09:45:59' WHERE board_id = 911");
        assertThat(plan(set).path("exclusions").get(0).path("reasonCode").asString()).isEqualTo("WINDOW_CONFLICT");

        jdbc.update("UPDATE board SET day_start = '23:59:01', day_end = '23:59:59' WHERE board_id = 911");
        var empty = plan(set);
        assertThat(empty.path("days").get(0).path("stops").size()).isZero();
        assertThat(empty.path("exclusions").get(0).path("reasonCode").asString()).isEqualTo("WINDOW_CONFLICT");
    }

    @Test
    void usesSuppliedOutboundAndReturnMinutes() throws Exception {
        jdbc.update("UPDATE board SET lodging_place_id = 1002 WHERE board_id = 911");
        long set = select(1);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        var minutes = Map.of(1001L, Map.of(1002L, 2), 1002L, Map.of(1001L, 3));
        when(routing.resolve(1002L, List.of(1001L))).thenReturn(Optional.of(new Matrix(1002L, minutes, false)));

        var result = plan(set);
        assertThat(result.path("approximateTravel").asBoolean()).isFalse();
        var day = result.path("days").valueStream().filter(d -> !d.path("stops").isEmpty()).findFirst().orElseThrow();
        assertThat(day.path("returnTravelMin").asInt()).isEqualTo(2);
        assertThat(day.path("stops").get(0).path("travelMin").asInt()).isEqualTo(3);
    }

    @Test
    void doesNotSaveDraftWhenTravelTimesAreUnavailableOrIncomplete() throws Exception {
        jdbc.update("UPDATE board SET lodging_place_id = 1002 WHERE board_id = 911");
        long set = select(1);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        var incomplete = new Matrix(1002L, Map.of(1002L, Map.of(1001L, 3)), false);
        when(routing.resolve(1002L, List.of(1001L))).thenReturn(Optional.empty()).thenReturn(Optional.of(incomplete));
        for (int i = 0; i < 2; i++) {
            submit(member, post(PLAN, set)).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("ERR_ROUTING_UNAVAILABLE"));
        }
        assertThat(spans.getFinishedSpanItems()).filteredOn(s -> s.getName().equals("itinerary"))
                .hasSize(2).allSatisfy(s -> assertFailure(s, "ROUTING_UNAVAILABLE"));
        assertThat(spans.getFinishedSpanItems()).extracting(SpanData::getName).doesNotContain("solver");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM itinerary WHERE candidate_set_id = ?",
                Long.class, set)).isZero();
    }

    @Test
    void needsNoTravelTimesForUnlocatedCandidates() throws Exception {
        jdbc.update("UPDATE card SET place_id = NULL WHERE card_id = 2001");
        long set = select(1);
        submit(member, patch("/api/v1/cards/2001").content("{\"version\":0,\"placeId\":1001}"))
                .andExpect(status().isOk());
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        var result = plan(set);
        assertThat(result.path("exclusions").get(0).path("reasonCode").asString()).isEqualTo("NO_LOCATION");
        assertThat(result.path("approximateTravel").asBoolean()).isFalse();
        verifyNoInteractions(routing);
    }

    @Test
    void explainsOversizedInputBeforeRequestingTravelTimes() throws Exception {
        jdbc.update("UPDATE board SET end_date = '2200-01-01' WHERE board_id = 911");
        long set = select(1);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        submit(member, post(PLAN, set)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_VALIDATION"))
                .andExpect(jsonPath("$.message").value("계산 규모가 너무 큽니다. 후보 수나 여행 기간을 줄여 주세요."));
        verifyNoInteractions(routing);
    }

    @Test
    void checksCurrentConditionsMembershipAndCsrf() throws Exception {
        long set = select(1);
        mvc.perform(post(PLAN, set).session(member)).andExpect(status().isForbidden());
        submit(new MockHttpSession(), post(PLAN, set)).andExpect(status().isUnauthorized());
        submit(session(902), post(PLAN, set)).andExpect(status().isForbidden());
        submit(member, post(PLAN, "x")).andExpect(status().isBadRequest());
        submit(member, post(PLAN, -1)).andExpect(status().isNotFound());
        submit(member, post(PLAN, set)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERR_CANDIDATE_SET_STALE"));
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated());
        jdbc.update("UPDATE candidate_set SET revision = revision + 1 WHERE candidate_set_id = ?", set);
        submit(member, post(PLAN, set)).andExpect(status().isConflict());
    }

    @Test
    void calculatesThirtyCandidatesOverThreeDaysWithinTenSeconds() throws Exception {
        long set = select(30);
        submit(member, post(INTERPRET, set)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mode").value("RULE_ONLY"))
                .andExpect(jsonPath("$.reason").value("NO_TEXT"));
        verifyNoInteractions(model);
        long start = System.nanoTime();
        var result = plan(set);
        assertThat(System.nanoTime() - start).isLessThan(10_000_000_000L);
        assertThat(result.path("score").path("hard").asLong()).isZero();
        assertThat(result.path("days").size()).isEqualTo(3);
        int count = result.path("exclusions").size();
        for (var day : result.path("days")) {
            count += day.path("stops").size();
        }
        assertThat(count).isEqualTo(30);
    }

    private SpanData span(String name) {
        return spans.getFinishedSpanItems().stream().filter(span -> span.getName().equals(name))
                .findFirst().orElseThrow();
    }

    private void assertFailure(SpanData span, String outcome) {
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(span.getAttributes().get(stringKey(METADATA + "outcome"))).isEqualTo(outcome);
        assertThat(span.getAttributes().toString()).doesNotContain("오전에", "저녁에", "장소", "constraintIds");
    }

    private void modelReturns(Condition... conditions) {
        String raw = json.writeValueAsString(Map.of("constraints", List.of(conditions)));
        when(model.name()).thenReturn("test-model");
        when(model.call(anyString(), anyString())).thenReturn(new ConstraintModel.Answer(raw, 100, 50));
    }

    private long select(int count) throws Exception {
        var ids = IntStream.rangeClosed(2001, 2000 + count).boxed().toList();
        var response = submit(member, post("/api/v1/boards/911/candidate-sets").content("{\"cardIds\":" + ids + "}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).path("candidateSetId").asLong();
    }

    private JsonNode plan(long set) throws Exception {
        var response = submit(member, post(PLAN, set)).andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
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
