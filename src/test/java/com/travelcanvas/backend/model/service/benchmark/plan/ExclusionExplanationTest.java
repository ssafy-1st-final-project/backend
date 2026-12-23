package com.travelcanvas.backend.model.service.benchmark.plan;

import java.time.LocalTime;
import java.util.List;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.benchmark.DevDataset;
import com.travelcanvas.backend.model.service.planner.Itinerary.Exclusion;
import com.travelcanvas.backend.model.service.planner.Itinerary.Reason;
import com.travelcanvas.backend.model.service.planner.ItineraryPlanner;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.Trip.Window;
import com.travelcanvas.backend.model.service.planner.VisitRule;
import com.travelcanvas.backend.model.service.planner.VisitRule.DayPin;
import com.travelcanvas.backend.model.service.planner.VisitRule.Meal;
import com.travelcanvas.backend.model.service.planner.VisitRule.Order;
import com.travelcanvas.backend.model.service.planner.VisitRule.Stay;
import com.travelcanvas.backend.model.service.planner.VisitRule.TimeWindow;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ExclusionExplanationTest {
    private final DevDataset dataset = new DevDataset(JsonMapper.builder().build());

    private PlanningInput input(String scenario, VisitRule... rules) {
        var source = dataset.scenario(scenario);
        return new PlanningInput(source.trip(), List.of(rules), source.weather());
    }

    @Test
    void explainsEachDev09ExclusionUsingTheDeliveredTimeWindows() {
        var input = input("dev09", new TimeWindow(1, 1, Meal.LUNCH.window()),
                new TimeWindow(2, 2, Meal.DINNER.window()), new Stay(3, 2, 120),
                new TimeWindow(4, 3, Meal.BREAKFAST.window()), new DayPin(5, 4, 2),
                new TimeWindow(6, 4, new Window(LocalTime.NOON, LocalTime.of(17, 0))));
        var plan = new ItineraryPlanner().plan(input);
        var messages = plan.exclusions().stream().collect(Collectors.toMap(Exclusion::cardId,
                exclusion -> ExclusionExplanation.explain(input, exclusion)));

        assertThat(messages).containsOnlyKeys(1L, 2L, 3L, 6L);
        assertThat(messages.get(1L)).contains("11:00–14:00", "16:00", "겹치지");
        assertThat(messages.get(2L)).contains("17:00–18:00", "60분", "120분");
        assertThat(messages.get(3L)).contains("09:00", "8분", "60분", "10:08", "10:00");
        assertThat(messages.get(6L)).contains("위치");
    }

    @Test
    void usesTheActualStayAndIntersectionRatherThanTheExpectedAnswer() {
        var input = input("dev09", new TimeWindow(1, 2, Meal.DINNER.window()),
                new TimeWindow(2, 2, new Window(LocalTime.of(17, 15), LocalTime.of(20, 0))),
                new Stay(3, 2, 75));
        var message = ExclusionExplanation.explain(input, new Exclusion(2, Reason.WINDOW_CONFLICT));

        assertThat(message).contains("17:15–18:00", "45분", "75분").doesNotContain("120분");
    }

    @Test
    void separatesARoundTripThatNeverFitsFromCompetitionWithOtherVisits() {
        var input = input("dev10");
        assertThat(ExclusionExplanation.explain(input, new Exclusion(5, Reason.NO_TIME)))
                .contains("왕복 40분", "체류 60분", "90분");
        assertThat(ExclusionExplanation.explain(input, new Exclusion(1, Reason.NO_TIME)))
                .isEqualTo(Reason.NO_TIME.text());
    }

    @Test
    void distinguishesAPinnedClosureFromAnOrderBlockingAnOtherwiseOpenVisit() {
        var closed = input("dev15", new DayPin(1, 5, 2), new Order(2, 1, 5));
        var ordered = input("dev15", new Order(1, 1, 5));
        var exclusion = new Exclusion(5, Reason.WINDOW_CONFLICT);

        assertThat(ExclusionExplanation.explain(closed, exclusion)).contains("2일차", "영업하지");
        assertThat(ExclusionExplanation.explain(ordered, exclusion)).contains("방문 순서");
    }

    @Test
    void preservesOtherSolverReasonsAndFallsBackWhenTimingEvidenceIsMissing() {
        var input = input("dev10");
        for (var reason : List.of(Reason.CLOSED, Reason.USER_AVOID, Reason.WEATHER_MISMATCH,
                Reason.WEATHER_UNKNOWN, Reason.WINDOW_CONFLICT, Reason.NO_TIME)) {
            assertThat(ExclusionExplanation.explain(input, new Exclusion(999, reason))).isEqualTo(reason.text());
        }
    }
}
