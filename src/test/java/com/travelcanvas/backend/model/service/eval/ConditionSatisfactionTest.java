package com.travelcanvas.backend.model.service.eval;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.VisitRule;
import com.travelcanvas.backend.model.service.planner.VisitRule.Preference;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConditionSatisfactionTest {
    private final LocalDate start = LocalDate.of(2027, 1, 1);
    private final Trip.Window lunch = new Trip.Window(LocalTime.of(11, 0), LocalTime.of(14, 0));
    private final Map<LocalDate, List<Trip.Window>> hours =
            Map.of(start, List.of(lunch), start.plusDays(1), List.of(lunch));
    private final Trip trip = new Trip(start, 2, lunch, 9, List.of(
            new Trip.Candidate(1, "관광지", 9L, hours), new Trip.Candidate(2, "관광지", 9L, hours),
            new Trip.Candidate(3, "기타", 9L, hours)), Map.of());
    private final Itinerary plan = new Itinerary(List.of(
            new Itinerary.Day(start, List.of(new Itinerary.Stop(1, lunch.start(), LocalTime.NOON, 0)), 0),
            new Itinerary.Day(start.plusDays(1), List.of(new Itinerary.Stop(2, lunch.start(), lunch.end(), 0)), 0)),
            List.of(new Itinerary.Exclusion(3, Itinerary.Reason.USER_AVOID)), new Itinerary.Score(0, 0, 0));

    @Test
    void countsOnlyVisitedPreferencesAndExplicitAvoidance() {
        assertThat(count(new VisitRule.Priority(1, 1, Preference.MUST_VISIT),
                new VisitRule.Priority(2, 2, Preference.NICE_TO_HAVE),
                new VisitRule.Priority(3, 3, Preference.AVOID))).isEqualTo(3);
        assertThat(count(new VisitRule.Priority(1, 1, Preference.AVOID),
                new VisitRule.Priority(2, 3, Preference.MUST_VISIT), new VisitRule.Stay(3, 3, 30))).isZero();
    }

    @Test
    void requiresBothVisitsInOrderAcrossDays() {
        assertThat(count(new VisitRule.Order(1, 1, 2))).isOne();
        assertThat(count(new VisitRule.Order(1, 2, 1), new VisitRule.Order(2, 1, 3),
                new VisitRule.Order(3, 3, 2))).isZero();
    }

    @Test
    void checksEachRuleAtInclusiveWindowBoundariesAndRequiresKnownWeather() {
        assertThat(count(new VisitRule.DayPin(1, 2, 2), new VisitRule.Stay(2, 2, 180),
                new VisitRule.MealSlot(3, 2, VisitRule.Meal.LUNCH), new VisitRule.TimeWindow(4, 2, lunch),
                new VisitRule.WeatherRequirement(5, 2, Weather.CLEAR))).isEqualTo(5);
        var shorter = new Trip.Window(lunch.start(), lunch.end().minusMinutes(1));
        assertThat(count(new VisitRule.DayPin(1, 2, 1), new VisitRule.Stay(2, 2, 179),
                new VisitRule.TimeWindow(3, 2, shorter), new VisitRule.WeatherRequirement(4, 1, Weather.CLEAR)))
                .isZero();
    }

    private int count(VisitRule... rules) {
        var input = new PlanningInput(trip, List.of(rules), Map.of(start.plusDays(1), Weather.CLEAR));
        return ConditionSatisfaction.count(input, plan);
    }
}
