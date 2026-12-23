package com.travelcanvas.backend.model.service.eval;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.eval.PlanScorer.Finding;
import com.travelcanvas.backend.model.service.eval.PlanScorer.Violation;
import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.Itinerary.Day;
import com.travelcanvas.backend.model.service.planner.Itinerary.Exclusion;
import com.travelcanvas.backend.model.service.planner.Itinerary.Reason;
import com.travelcanvas.backend.model.service.planner.Itinerary.Score;
import com.travelcanvas.backend.model.service.planner.Itinerary.Stop;
import com.travelcanvas.backend.model.service.planner.PlannerFixtures;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;
import com.travelcanvas.backend.model.service.planner.Trip.Window;
import com.travelcanvas.backend.model.service.planner.VisitRule;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class PlanScorerTest {
    private final PlanScorer scorer = new PlanScorer();

    @Test
    void recomputesBothLegsAndDetectsOvertimeEvenWithAClaimedPerfectScore() {
        var trip = PlannerFixtures.singleVisit(21);
        var stop = new Stop(101, LocalTime.of(9, 10), LocalTime.of(10, 10), 0);
        var day = new Day(trip.startDate(), List.of(stop), 0);
        var grade = scorer.evaluate(trip, new Itinerary(List.of(day), List.of(), new Score(0, 0, 0)));

        assertThat(grade.feasible()).isFalse();
        assertThat(grade.travelMinutes()).isEqualTo(31);
        assertThat(grade.score()).isEqualTo(new Score(-3, 0, -31));
        assertThat(grade.findings()).extracting(Finding::violation)
                .containsExactly(Violation.TRAVEL, Violation.RETURN_TRAVEL, Violation.ACTIVITY_HOURS);
    }

    @Test
    void detectsVisitsAcrossBreaksAndBeforePossibleArrival() throws IOException {
        var trip = PlannerFixtures.fixture();
        var first = new Stop(101, LocalTime.of(9, 20), LocalTime.of(10, 20), 10);
        var second = new Stop(102, LocalTime.of(10, 25), LocalTime.of(11, 20), 15);
        var day = new Day(trip.startDate(), List.of(first, second), 20);
        var grade = scorer.evaluate(trip, new Itinerary(List.of(day), List.of(), new Score(0, 0, 0)));

        assertThat(grade.findings()).extracting(Finding::violation)
                .contains(Violation.DAYS, Violation.ARRIVAL, Violation.DURATION, Violation.OPENING_HOURS,
                        Violation.MISSING_CARD);
    }

    @Test
    void detectsDuplicatesUnknownCardsAndMissingLocations() throws IOException {
        var trip = PlannerFixtures.fixture();
        var stop = new Stop(101, LocalTime.of(9, 20), LocalTime.of(10, 20), 10);
        var missing = new Stop(105, LocalTime.of(10, 30), LocalTime.of(11, 0), 10);
        var day = new Day(trip.startDate(), List.of(stop, stop, missing), 12);
        var exclusions = List.of(new Exclusion(101, Reason.NO_TIME), new Exclusion(404, Reason.CLOSED));
        var grade = scorer.evaluate(trip, new Itinerary(List.of(day), exclusions, new Score(0, 0, 0)));

        assertThat(grade.visited()).isOne();
        assertThat(grade.findings()).extracting(Finding::violation)
                .contains(Violation.DUPLICATE_CARD, Violation.UNKNOWN_CARD, Violation.NO_LOCATION);
    }

    @Test
    void noTimeRequiresInsufficientTimeIncludingTheReturnTrip() {
        for (int back : List.of(20, 21)) {
            var trip = PlannerFixtures.singleVisit(back);
            var day = new Day(trip.startDate(), List.of(), 0);
            var result = new Itinerary(List.of(day), List.of(new Exclusion(101, Reason.NO_TIME)), new Score(0, 0, 0));
            var grade = scorer.evaluate(trip, result);
            assertThat(grade.feasible()).isTrue();
            assertThat(grade.correctReasons()).isEqualTo(back == 20 ? 0 : 1);
        }
    }

    @Test
    void rejectsNoTimeWhenTheDetourFitsBeforeTheNextVisit() {
        var trip = PlannerFixtures.waitingGap();
        var first = new Stop(12, LocalTime.of(9, 40), LocalTime.of(10, 40), 40);
        var next = new Stop(6, LocalTime.of(12, 15), LocalTime.of(13, 15), 22);
        var day = new Day(trip.startDate(), List.of(first, next), 22);
        var result = new Itinerary(List.of(day), List.of(new Exclusion(13, Reason.NO_TIME)), new Score(0, 0, -385));
        var grade = scorer.evaluate(trip, result);
        assertThat(grade.feasible()).isTrue();
        assertThat(grade.correctReasons()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"07:30", "10:30"})
    void outOfHoursVisitCannotExtendTheGapForAnotherCandidate(String arrival) {
        var date = LocalDate.of(2027, 1, 15);
        var activity = new Window(LocalTime.of(9, 0), LocalTime.of(10, 10));
        var hours = Map.of(date, List.of(new Window(LocalTime.of(7, 0), LocalTime.NOON)));
        var cards = List.of(new Candidate(2, "관광지", 2L, hours), new Candidate(3, "관광지", 3L, hours));
        var trip = new Trip(date, 1, activity, 1, cards, Map.of(
                1L, Map.of(2L, 10, 3L, 10), 2L, Map.of(1L, 10, 3L, 10), 3L, Map.of(1L, 10, 2L, 10)));
        var start = LocalTime.parse(arrival);
        var day = new Day(date, List.of(new Stop(2, start, start.plusHours(1), 10)), 10);
        var result = new Itinerary(List.of(day), List.of(new Exclusion(3, Reason.NO_TIME)), new Score(0, 0, 0));

        var grade = scorer.evaluate(trip, result);

        assertThat(grade.findings()).extracting(Finding::violation).contains(Violation.ACTIVITY_HOURS);
        // 활동시간 70분 안에는 이동 20분과 체류 60분이 모두 들어가지 않는다.
        assertThat(grade.correctReasons()).isOne();
    }

    @Test
    void independentScorerRejectsIncorrectTimesDatesWeatherAndOrderEvenWithPerfectReportedScore() {
        var date = LocalDate.of(2027, 1, 15);
        var activity = new Window(LocalTime.of(9, 0), LocalTime.of(21, 0));
        var hours = Map.of(date, List.of(activity), date.plusDays(1), List.of(activity));
        var cards = List.of(new Candidate(1, "관광지", 1L, hours), new Candidate(2, "관광지", 1L, hours));
        var trip = new Trip(date, 2, activity, 1, cards, Map.of());
        var input = new PlanningInput(trip, List.of(new VisitRule.DayPin(1, 1, 2),
                new VisitRule.TimeWindow(2, 1, new Window(LocalTime.of(10, 0), LocalTime.NOON)),
                new VisitRule.WeatherRequirement(3, 1, Weather.RAIN), new VisitRule.Order(4, 2, 1),
                new VisitRule.Stay(5, 2, 120), new VisitRule.TimeWindow(6, 2, VisitRule.Meal.DINNER.window())),
                Map.of(date, Weather.CLEAR));
        var first = new Stop(1, LocalTime.of(9, 0), LocalTime.of(10, 0), 0);
        var second = new Stop(2, LocalTime.of(10, 0), LocalTime.of(11, 0), 0);
        var submitted = new Itinerary(List.of(new Day(date, List.of(first, second), 0),
                new Day(date.plusDays(1), List.of(), 0)), List.of(), new Score(0, 0, 0));

        var grade = scorer.evaluate(input, submitted);
        assertThat(scorer.feasible(input, submitted)).isFalse();
        assertThat(grade.feasible()).isFalse();
        assertThat(grade.findings()).extracting(Finding::violation).containsExactlyInAnyOrder(
                Violation.DAY_PIN, Violation.TIME_WINDOW, Violation.WEATHER,
                Violation.DURATION, Violation.TIME_WINDOW, Violation.ORDER);
    }

    @Test
    void conflictingDurationsFailInEitherOrderEvenWhenTheCardWasExcluded() {
        var trip = PlannerFixtures.singleVisit(20);
        var stop = new Stop(101, LocalTime.of(9, 10), LocalTime.of(10, 10), 10);
        var visited = new Itinerary(List.of(new Day(trip.startDate(), List.of(stop), 20)),
                List.of(), new Score(0, 0, 0));
        var excluded = new Itinerary(List.of(new Day(trip.startDate(), List.of(), 0)),
                List.of(new Exclusion(101, Reason.NO_TIME)), new Score(0, 0, 0));
        List<VisitRule> rules = List.of(new VisitRule.Stay(1, 101, 60), new VisitRule.Stay(2, 101, 90));
        for (var order : List.of(rules, rules.reversed())) {
            var input = new PlanningInput(trip, order, Map.of());
            for (var result : List.of(visited, excluded)) {
                var grade = scorer.evaluate(input, result);
                assertThat(scorer.feasible(input, result)).isFalse();
                assertThat(grade.findings()).extracting(Finding::violation).containsExactly(Violation.DURATION);
                assertThat(grade.correctReasons()).isZero();
            }
        }
        var duplicate = new PlanningInput(trip, List.of(rules.getFirst(), new VisitRule.Stay(3, 101, 60)), Map.of());
        assertThat(scorer.feasible(duplicate, visited)).isTrue();
    }

    @Test
    void distinguishesIncorrectReasonsFromInfeasibleTimelines() {
        var trip = PlannerFixtures.singleVisit(21);
        var day = new Day(trip.startDate(), List.of(), 0);
        var exclusions = List.of(new Exclusion(101, Reason.CLOSED));
        var submitted = new Itinerary(List.of(day), exclusions, new Score(0, 0, 0));
        var grade = scorer.evaluate(trip, submitted);

        assertThat(scorer.feasible(PlanningInput.baseline(trip), submitted)).isTrue();
        assertThat(grade.feasible()).isTrue();
        assertThat(grade.excluded()).isOne();
        assertThat(grade.correctReasons()).isZero();
        assertThat(grade.score().soft()).isEqualTo(-91);
    }
}
