package com.travelcanvas.backend.model.service.planner;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.eval.PlanScorer;
import com.travelcanvas.backend.model.service.planner.Itinerary.Exclusion;
import com.travelcanvas.backend.model.service.planner.Itinerary.Reason;
import com.travelcanvas.backend.model.service.planner.Itinerary.Score;
import com.travelcanvas.backend.model.service.planner.Itinerary.Stop;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;
import com.travelcanvas.backend.model.service.planner.Trip.Window;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.json.JsonMapper;

import static com.travelcanvas.backend.model.service.planner.PlannerFixtures.fixture;
import static com.travelcanvas.backend.model.service.planner.PlannerFixtures.singleVisit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(10)
class A0PlannerTest {
    private static final LocalDate DATE = LocalDate.of(2027, 1, 15);
    private final ItineraryPlanner itineraries = new ItineraryPlanner();
    private final A0Planner planner = new A0Planner(itineraries);

    private record Preview(Itinerary itinerary, PlanScorer.Evaluation evaluation) {
    }

    @Test
    void reproducesTwoDaysWithWaitingBreaksAndUnassignedCards() throws IOException {
        var trip = fixture();
        var result = planner.plan(trip);
        assertThat(result.days()).hasSize(2);
        assertThat(result.days().getFirst().stops()).containsExactly(
                new Stop(101, LocalTime.of(9, 20), LocalTime.of(10, 20), 10),
                new Stop(102, LocalTime.of(11, 0), LocalTime.of(12, 0), 15));
        assertThat(result.days().getLast().stops()).containsExactly(
                new Stop(103, LocalTime.of(10, 0), LocalTime.of(11, 30), 25));
        assertThat(result.days().getLast().returnTravelMin()).isEqualTo(35);
        assertThat(result.exclusions()).containsExactly(
                new Exclusion(104, Reason.CLOSED),
                new Exclusion(105, Reason.NO_LOCATION),
                new Exclusion(106, Reason.WINDOW_CONFLICT));
        assertThat(result.score()).isEqualTo(new Score(0, 0, -1307));
        assertThat(planner.plan(trip)).isEqualTo(result);
        var evaluation = new PlanScorer().evaluate(trip, result);
        assertThat(evaluation.feasible()).isTrue();
        assertThat(evaluation.score()).isEqualTo(result.score());
        assertThat(evaluation.travelMinutes()).isEqualTo(105);
        assertThat(evaluation.correctReasons()).isEqualTo(3);
        JsonMapper.builder().build().writerWithDefaultPrettyPrinter().writeValue(
                Path.of("target", "a0-preview.json").toFile(), new Preview(result, evaluation));
    }

    private RoutePlan baselinePlan(Trip trip) {
        return new RoutePlan(trip, VisitRules.compile(PlanningInput.baseline(trip)));
    }

    @Test
    void fillsWaitingTimeWithoutMovingEitherVisitAndUpdatesTravelAndScore() {
        var trip = PlannerFixtures.waitingGap();
        var solved = baselinePlan(trip);
        solved.routes.getFirst().visits.addAll(trip.candidates().subList(0, 2));
        solved.score = new RouteScoreCalculator().calculateScore(solved);

        var result = itineraries.itinerary(solved);
        assertThat(result.days().getFirst().stops()).containsExactly(
                new Stop(12, LocalTime.of(9, 40), LocalTime.of(10, 40), 40),
                new Stop(13, LocalTime.of(10, 47), LocalTime.of(11, 47), 7),
                new Stop(6, LocalTime.of(12, 15), LocalTime.of(13, 15), 25));
        assertThat(result.exclusions()).isEmpty();
        assertThat(result.score()).isEqualTo(new Score(0, 0, -94));
        var grade = new PlanScorer().evaluate(trip, result);
        assertThat(grade.findings()).isEmpty();
        assertThat(grade.score()).isEqualTo(result.score());
    }

    @Test
    void fillsAnEmptyDayOnlyIfTheReturnFits() {
        for (int back : List.of(20, 21)) {
            var trip = singleVisit(back);
            var empty = baselinePlan(trip);
            empty.score = new RouteScoreCalculator().calculateScore(empty);
            var result = itineraries.itinerary(empty);
            var grade = new PlanScorer().evaluate(trip, result);
            assertThat(grade.findings()).isEmpty();
            assertThat(grade.visited()).isEqualTo(back == 20 ? 1 : 0);
            assertThat(grade.correctReasons()).isEqualTo(grade.excluded());
            assertThat(grade.score()).isEqualTo(result.score());
        }
    }

    @Test
    void allowsExactReturnButRejectsOneMinuteOvertime() {
        var exact = planner.plan(singleVisit(20));
        assertThat(exact.days().getFirst().stops()).containsExactly(
                new Stop(101, LocalTime.of(9, 10), LocalTime.of(10, 10), 10));
        assertThat(exact.score()).isEqualTo(new Score(0, 0, -30));
        var late = singleVisit(21);
        var result = planner.plan(late);
        assertThat(result.days().getFirst().stops()).isEmpty();
        assertThat(result.exclusions()).containsExactly(new Exclusion(101, Reason.NO_TIME));
        assertThat(new PlanScorer().evaluate(late, result).feasible()).isTrue();
    }

    @Test
    void preservesEmptyDaysWithoutSendingMissingLocationsToSolver() {
        var activity = new Window(LocalTime.of(9, 0), LocalTime.of(17, 0));
        var missing = new Candidate(99, "관광지", null, Map.of());
        var trip = new Trip(DATE, 2, activity, 1, List.of(missing), Map.of());
        var result = planner.plan(trip);
        assertThat(result.days()).hasSize(2).allMatch(day -> day.stops().isEmpty());
        assertThat(result.exclusions()).containsExactly(new Exclusion(99, Reason.NO_LOCATION));
        assertThat(result.score()).isEqualTo(new Score(0, 0, 0));
    }

    @Test
    void rejectsLodgingDuplicatesMissingHoursAndIncompleteMatrix() {
        var trip = singleVisit(20);
        var card = trip.candidates().getFirst();
        assertThatThrownBy(() -> new Candidate(5, "숙소", 2L, card.hours()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Trip(DATE, 1, trip.activity(), 1, List.of(card, card), trip.travelMinutes()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Trip(DATE, 2, trip.activity(), 1, List.of(card), trip.travelMinutes()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Trip(DATE, 1, trip.activity(), 1, List.of(card), Map.of(1L, Map.of(2L, 10))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void prefersTheShorterDirectedRouteForTheSameNumberOfVisits() {
        var activity = new Window(LocalTime.of(9, 0), LocalTime.of(17, 0));
        var hours = Map.of(DATE, List.of(activity));
        var first = new Candidate(11, "기타", 2L, hours);
        var second = new Candidate(12, "쇼핑", 3L, hours);
        var matrix = Map.of(1L, Map.of(2L, 40, 3L, 5),
                2L, Map.of(1L, 5, 3L, 40), 3L, Map.of(1L, 40, 2L, 5));
        var result = planner.plan(new Trip(DATE, 1, activity, 1, List.of(first, second), matrix));
        assertThat(result.days().getFirst().stops()).extracting(Stop::cardId).containsExactly(12L, 11L);
        assertThat(result.score()).isEqualTo(new Score(0, 0, -15));
    }

    @Test
    void countsDistinctCardsAtOnePlaceWithoutInventingATransfer() {
        var activity = new Window(LocalTime.of(9, 0), LocalTime.of(11, 0));
        var hours = Map.of(DATE, List.of(activity));
        var cards = List.of(new Candidate(11, "관광지", 2L, hours), new Candidate(12, "관광지", 2L, hours),
                new Candidate(13, "관광지", 2L, hours));
        var trip = new Trip(DATE, 1, activity, 2, cards, Map.of());
        var result = planner.plan(trip);
        var evaluation = new PlanScorer().evaluate(trip, result);
        assertThat(evaluation.feasible()).isTrue();
        assertThat(evaluation.visited()).isEqualTo(2);
        assertThat(evaluation.travelMinutes()).isZero();
        assertThat(result.exclusions()).extracting(Exclusion::reasonCode).containsExactly(Reason.NO_TIME);
        assertThat(result.score()).isEqualTo(new Score(0, 0, -121));
    }

    @Test
    void schedulesThirtyCandidatesOverThreeDays() {
        var activity = new Window(LocalTime.of(9, 0), LocalTime.of(21, 0));
        var slots = List.of(activity);
        var hours = Map.of(DATE, slots, DATE.plusDays(1), slots, DATE.plusDays(2), slots);
        var cards = new ArrayList<Candidate>();
        var matrix = new HashMap<Long, Map<Long, Integer>>();
        for (long from = 0; from <= 30; from++) {
            var row = new HashMap<Long, Integer>();
            for (long to = 0; to <= 30; to++) {
                row.put(to, (int) (5 + Math.abs(from - to)));
            }
            matrix.put(from, row);
            if (from > 0) {
                cards.add(new Candidate(from, "쇼핑", from, hours));
            }
        }
        var trip = new Trip(DATE, 3, activity, 0, cards, matrix);
        var result = planner.plan(trip);
        var grade = new PlanScorer().evaluate(trip, result);
        assertThat(grade.findings()).isEmpty();
        assertThat(grade.score()).isEqualTo(result.score());
        assertThat(grade.visited()).isEqualTo(30);
    }
}
