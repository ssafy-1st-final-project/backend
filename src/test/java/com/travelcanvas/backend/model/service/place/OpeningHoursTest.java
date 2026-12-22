package com.travelcanvas.backend.model.service.place;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.planner.ItineraryPlanner;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;
import com.travelcanvas.backend.model.service.planner.Trip.Window;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class OpeningHoursTest {
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 21);

    private final JsonMapper json = new JsonMapper();

    @Test
    void appliesFallbackOnlyToDatesWithoutUsableHours() {
        var schedule = json.readTree("""
                {"MONDAY":[{"start":"10:00","end":"13:00"},{"start":"14:00","end":"17:00"}],
                 "TUESDAY":[],"WEDNESDAY":[{"start":"10:00","end":"09:00"}],
                 "2026-12-28":[]}
                """);

        assertThat(OpeningHours.on(schedule, MONDAY)).isEqualTo(new OpeningHours(List.of(
                new Window(LocalTime.of(10, 0), LocalTime.of(13, 0)),
                new Window(LocalTime.of(14, 0), LocalTime.of(17, 0))), false));
        assertThat(OpeningHours.on(schedule, MONDAY.plusDays(1))).isEqualTo(new OpeningHours(List.of(), false));
        assertThat(OpeningHours.on(schedule, MONDAY.plusWeeks(1))).isEqualTo(new OpeningHours(List.of(), false));
        var fallback = new OpeningHours(List.of(new Window(LocalTime.of(9, 0), LocalTime.of(18, 0))), true);
        assertThat(OpeningHours.on(schedule, MONDAY.plusDays(2))).isEqualTo(fallback);
        assertThat(OpeningHours.on(schedule, MONDAY.plusDays(3))).isEqualTo(fallback);
        assertThat(OpeningHours.on(null, MONDAY)).isEqualTo(fallback);
    }

    @Test
    void plannerUsesFallbackAsVisitWindow() {
        var unverified = OpeningHours.on(json.createObjectNode(), MONDAY);
        var card = new Candidate(7, "관광지", 2L, Map.of(MONDAY, unverified.windows()));
        var route = Map.of(1L, Map.of(2L, 0), 2L, Map.of(1L, 0));
        var early = new Trip(MONDAY, 1, new Window(LocalTime.of(7, 0), LocalTime.of(21, 0)),
                1, List.of(card), route);
        var late = new Trip(MONDAY, 1, new Window(LocalTime.of(18, 0), LocalTime.of(21, 0)),
                1, List.of(card), route);
        var planner = new ItineraryPlanner();

        var stops = planner.plan(PlanningInput.baseline(early)).days().getFirst().stops();
        assertThat(stops).singleElement().satisfies(stop -> assertThat(stop.arriveAt()).isEqualTo(LocalTime.of(9, 0)));
        assertThat(planner.plan(PlanningInput.baseline(late)).days().getFirst().stops()).isEmpty();
    }
}
