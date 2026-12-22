package com.travelcanvas.backend.model.service.planner;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import com.travelcanvas.backend.exception.PlanConflictException;
import com.travelcanvas.backend.model.service.eval.PlanScorer;
import com.travelcanvas.backend.model.service.planner.Itinerary.Day;
import com.travelcanvas.backend.model.service.planner.Itinerary.Exclusion;
import com.travelcanvas.backend.model.service.planner.Itinerary.Reason;
import com.travelcanvas.backend.model.service.planner.Itinerary.Score;
import com.travelcanvas.backend.model.service.planner.Itinerary.Stop;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;
import com.travelcanvas.backend.model.service.planner.Trip.Window;
import com.travelcanvas.backend.model.service.planner.VisitRule.DayPin;
import com.travelcanvas.backend.model.service.planner.VisitRule.Meal;
import com.travelcanvas.backend.model.service.planner.VisitRule.MealSlot;
import com.travelcanvas.backend.model.service.planner.VisitRule.Order;
import com.travelcanvas.backend.model.service.planner.VisitRule.Preference;
import com.travelcanvas.backend.model.service.planner.VisitRule.Priority;
import com.travelcanvas.backend.model.service.planner.VisitRule.Stay;
import com.travelcanvas.backend.model.service.planner.VisitRule.TimeWindow;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import com.travelcanvas.backend.model.service.planner.VisitRule.WeatherRequirement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Timeout(10)
class ItineraryPlannerTest {
    private static final LocalDate DATE = LocalDate.of(2027, 1, 15);
    private static final ItineraryPlanner PLANNER = new ItineraryPlanner();

    @Test
    void returnsAllReasonTemplatesAndUsesDefaultStaysWithoutConditions() throws IOException {
        var trip = PlannerFixtures.fixture();
        var result = checked(trip, List.of(), Map.of());
        assertThat(result).isEqualTo(PLANNER.plan(PlanningInput.baseline(trip)));
        assertThat(result.score()).isEqualTo(new Score(0, 0, -1307));
        assertThat(Reason.values()).extracting(Reason::text).doesNotHaveDuplicates()
                .allSatisfy(text -> assertThat(text).isNotBlank().hasSizeLessThanOrEqualTo(200));
        assertThat(Reason.NO_LOCATION.text()).isEqualTo("위치가 없어 계산에서 뺐습니다. 위치를 지정하고 다시 계산하세요.");
    }

    @Test
    void unlocatedCardsDoNotCauseInfeasibilityOrRequireAVisit() {
        var missing = new Candidate(1, "관광지", null, Map.of());
        var trip = new Trip(DATE, 2, window("09:00", "13:00"), 1, List.of(missing), Map.of());
        var result = checked(trip, List.of(new Priority(1, 1, Preference.MUST_VISIT),
                new DayPin(2, 1, 2), new DayPin(3, 1, 1)), Map.of());
        assertThat(result.days()).hasSize(2).allMatch(day -> day.stops().isEmpty());
        assertThat(result.exclusions()).containsExactly(new Exclusion(1, Reason.NO_LOCATION));
        assertThat(result.score()).isEqualTo(new Score(0, 0, 0));
    }

    @ParameterizedTest
    @CsvSource({"BREAKFAST,07:00", "LUNCH,11:00", "DINNER,17:00"})
    void mealSlotHoldsTheWholeVisitOnTheRequestedDay(String meal, String expected) {
        var trip = trip(1, 2, "06:00", "22:00");
        List<VisitRule> rules = List.of(new DayPin(1, 1, 2), new MealSlot(2, 1, Meal.valueOf(meal)),
                new Stay(3, 1, 120), new WeatherRequirement(4, 1, Weather.RAIN));
        var result = checked(trip, rules, Map.of(DATE, Weather.CLEAR, DATE.plusDays(1), Weather.RAIN));
        var start = LocalTime.parse(expected);
        assertThat(result.days().getFirst().stops()).isEmpty();
        assertThat(result.days().getLast().stops()).containsExactly(new Stop(1, start, start.plusHours(2), 0));
    }

    @Test
    void respectsActiveTimeAndDurationAndReturnsToCategoryDurationWhenDisabled() {
        var trip = trip(1, 1, "09:00", "21:00");
        var dinner = hours(1, 1, "18:00", "20:00");
        var edited = checked(trip, List.of(dinner, new Stay(2, 1, 120)), Map.of());
        assertThat(edited.days().getFirst().stops()).containsExactly(stop(1, "18:00", "20:00"));
        var fallback = checked(trip, List.of(dinner), Map.of());
        assertThat(fallback.days().getFirst().stops()).containsExactly(stop(1, "18:00", "19:00"));
    }

    @Test
    void separatesUnknownForecastFromMismatchAndRechecksOnlyPossibleDates() {
        var trip = trip(2, 2, "09:00", "13:00");
        List<VisitRule> rules = List.of(new WeatherRequirement(1, 1, Weather.RAIN),
                new WeatherRequirement(2, 2, Weather.RAIN), new DayPin(3, 2, 1));
        var result = checked(trip, rules, Map.of(DATE, Weather.CLEAR));
        assertThat(result.exclusions()).containsExactly(new Exclusion(1, Reason.WEATHER_UNKNOWN),
                new Exclusion(2, Reason.WEATHER_MISMATCH));
        var rainy = checked(trip, rules, Map.of(DATE, Weather.CLEAR, DATE.plusDays(1), Weather.RAIN));
        assertThat(rainy.days().getLast().stops()).extracting(Stop::cardId).containsExactly(1L);
        assertThat(rainy.exclusions()).containsExactly(new Exclusion(2, Reason.WEATHER_MISMATCH));
    }

    @Test
    void prioritizesRequiredThenPreferredAndDoesNotReinsertAvoidedVisits() {
        var trip = trip(4, 1, "09:00", "11:00");
        List<VisitRule> rules = List.of(new Priority(1, 2, Preference.AVOID),
                new Priority(2, 3, Preference.NICE_TO_HAVE), new Priority(3, 4, Preference.MUST_VISIT));
        var result = checked(trip, rules, Map.of());
        assertThat(result.days().getFirst().stops()).extracting(Stop::cardId).containsExactlyInAnyOrder(3L, 4L);
        assertThat(result.exclusions()).containsExactly(new Exclusion(1, Reason.NO_TIME),
                new Exclusion(2, Reason.USER_AVOID));
        assertThat(result.score()).isEqualTo(new Score(0, 0, -121));
        var full = checked(trip(4, 1, "09:00", "15:00"), rules, Map.of());
        assertThat(full.exclusions()).containsExactly(new Exclusion(2, Reason.USER_AVOID));

        var shortTrip = checked(trip(4, 1, "09:00", "10:00"), rules, Map.of());
        assertThat(shortTrip.days().getFirst().stops()).extracting(Stop::cardId).containsExactly(4L);
        assertThat(shortTrip.score()).isEqualTo(new Score(0, 0, -183));
    }

    @ParameterizedTest
    @CsvSource({"1,2,3", "2,1,3", "1,3,2", "2,3,1", "3,1,2", "3,2,1"})
    void prioritizesOneRequiredVisitOverTwoOptionalStopsInAnyCreationOrder(long first, long second, long third) {
        var hours = Map.of(DATE, List.of(window("09:00", "18:00")));
        var places = List.of(first, second, third);
        var cards = new ArrayList<Candidate>();
        for (long place : places) {
            cards.add(new Candidate(cards.size() + 1, place == 3 ? "관광지" : "기타", place, hours));
        }
        // 공항(0), 용두암(1), 관덕정(2), 귤림서원(3) 사이의 근사 이동시간을 분 단위로 고정한다.
        var travel = Map.of(
                0L, Map.of(1L, 5, 2L, 6, 3L, 7),
                1L, Map.of(0L, 5, 2L, 2, 3L, 4),
                2L, Map.of(0L, 6, 1L, 2, 3L, 2),
                3L, Map.of(0L, 7, 1L, 4, 2L, 2));
        var trip = new Trip(DATE, 1, window("09:00", "10:30"), 0, cards, travel);
        long required = places.indexOf(3L) + 1;

        List<VisitRule> rules = List.of(new Priority(1, required, Preference.MUST_VISIT));
        var result = checked(trip, rules, Map.of());

        var day = result.days().getFirst();
        assertThat(day.stops()).containsExactly(new Stop(required, LocalTime.of(9, 7), LocalTime.of(10, 7), 7));
        assertThat(day.returnTravelMin()).isEqualTo(7);
        assertThat(result.score().medium()).isZero();

        // 귤림서원에서 복귀할 시간이 1분 모자라면 나머지 두 곳을 방문할 수 있다.
        var shorter = new Trip(DATE, 1, window("09:00", "10:13"), 0, cards, travel);
        var limited = checked(shorter, rules, Map.of());
        assertThat(limited.exclusions()).containsExactly(new Exclusion(required, Reason.NO_TIME));
        assertThat(limited.score().medium()).isEqualTo(-1);
    }

    @Test
    void impossibleRequiredVisitRemainsAnExclusionWithMediumPenalty() {
        List<VisitRule> rules = List.of(new Priority(1, 1, Preference.MUST_VISIT), hours(2, 1, "17:00", "21:00"));
        var result = checked(trip(1, 1, "09:00", "16:00"), rules, Map.of());
        assertThat(result.score().medium()).isEqualTo(-1);
        assertThat(result.exclusions()).containsExactly(new Exclusion(1, Reason.WINDOW_CONFLICT));
    }

    @Test
    void enforcesOrderAcrossDaysAndRejectsAReinsertionThatBreaksOrder() {
        var trip = trip(3, 2, "09:00", "11:00");
        var result = checked(trip, List.of(new Order(1, 3, 2), new Order(2, 2, 1)), Map.of());
        assertThat(result.days()).flatExtracting(Day::stops).extracting(Stop::cardId).containsExactly(3L, 2L, 1L);
        var late = new Candidate(1, "관광지", 1L, Map.of(DATE, List.of(window("10:00", "11:00"))));
        var early = new Candidate(2, "관광지", 1L, Map.of(DATE, List.of(window("09:00", "10:00"))));
        var singleDay = new Trip(DATE, 1, trip.activity(), 1, List.of(late, early), Map.of());
        var limited = checked(singleDay, List.of(new Order(3, 1, 2),
                new Priority(4, 1, Preference.MUST_VISIT)), Map.of());
        assertThat(limited.days().getFirst().stops()).containsExactly(stop(1, "10:00", "11:00"));
        assertThat(limited.exclusions()).containsExactly(new Exclusion(2, Reason.WINDOW_CONFLICT));
    }

    @Test
    void reversedTimeWindowsConflictOnlyWhenTheNextDayIsUnavailable() {
        List<VisitRule> reversed = List.of(hours(1, 1, "10:00", "11:00"), hours(2, 2, "09:00", "10:00"),
                new Order(3, 1, 2), new Priority(4, 1, Preference.MUST_VISIT),
                new Stay(5, 1, 45), new Stay(6, 2, 45));
        conflict(trip(2, 1, "09:00", "11:00"), reversed, 1L, 2L, 3L);
        var twoDays = trip(2, 2, "09:00", "11:00");
        var result = checked(twoDays, reversed, Map.of());
        assertThat(result.days().getFirst().stops()).containsExactly(stop(1, "10:00", "10:45"));
        assertThat(result.days().getLast().stops()).containsExactly(stop(2, "09:00", "09:45"));
        var pinned = new ArrayList<>(reversed);
        pinned.add(new DayPin(7, 2, 1));
        conflict(twoDays, pinned, 1L, 2L, 3L, 7L);
    }

    @Test
    void checksBothOrdersForUnlinkedVisitsOnTheSameDay() {
        var trip = trip(2, 1, "09:00", "13:00");
        List<VisitRule> rules = List.of(hours(1, 1, "09:00", "13:00"), new Stay(2, 1, 180),
                hours(3, 2, "10:00", "11:00"), new Stay(4, 2, 15),
                new Priority(5, 2, Preference.MUST_VISIT), hours(6, 1, "09:00", "14:00"));
        conflict(trip, rules, 1L, 2L, 3L, 4L);

        var touching = new ArrayList<>(rules);
        touching.set(2, hours(3, 2, "09:45", "10:00"));
        assertThat(checked(trip, touching, Map.of()).days().getFirst().stops()).containsExactly(
                stop(2, "09:45", "10:00"), stop(1, "10:00", "13:00"));
    }

    @Test
    void checksCombinedDemandWithinOverlappingWindowsWithoutCountingOtherVisits() {
        conflict(trip(4, 1, "09:00", "18:00"), List.of(
                hours(1, 1, "09:00", "10:00"), new Stay(2, 1, 30),
                hours(3, 2, "09:10", "10:10"), new Stay(4, 2, 30),
                hours(5, 3, "09:15", "10:15"), new Stay(6, 3, 30),
                hours(7, 4, "15:00", "17:00"), new Stay(8, 4, 45)), 1L, 2L, 3L, 4L, 5L, 6L);
    }

    @Test
    void distinguishesPinnedDatesFromWindowsThatRepeatAcrossTheTrip() {
        var twoDays = trip(2, 2, "09:00", "18:00");
        List<VisitRule> rules = List.of(hours(1, 1, "09:00", "10:00"), new Stay(2, 1, 60),
                hours(3, 2, "09:00", "10:00"), new Stay(4, 2, 60), new DayPin(5, 1, 1));
        assertThat(checked(twoDays, rules, Map.of()).days()).allSatisfy(day -> assertThat(day.stops()).hasSize(1));

        var pinned = new ArrayList<>(rules);
        pinned.add(new DayPin(6, 2, 1));
        conflict(twoDays, pinned, 1L, 2L, 3L, 4L, 5L, 6L);

        var thirdVisit = new ArrayList<>(rules);
        thirdVisit.add(hours(7, 3, "09:00", "10:00"));
        thirdVisit.add(new Stay(8, 3, 60));
        conflict(trip(3, 2, "09:00", "18:00"), thirdVisit, 1L, 2L, 3L, 4L, 7L, 8L);
    }

    @Test
    void leavesInsufficientActivityTimeAndDefaultDurationsAsExclusions() {
        var trip = trip(2, 1, "09:00", "10:00");
        var limited = checked(trip, List.of(new Stay(1, 1, 60), new Stay(2, 2, 60)), Map.of());
        assertThat(limited.exclusions()).extracting(Exclusion::reasonCode).containsExactly(Reason.NO_TIME);
        var defaults = checked(trip, List.of(hours(1, 1, "09:00", "10:00"), hours(2, 2, "09:00", "10:00")), Map.of());
        assertThat(defaults.exclusions()).extracting(Exclusion::reasonCode).containsExactly(Reason.NO_TIME);
    }

    @Test
    void checksMealWindowsAcrossAnOrderChainAndOnlyCountsExplicitDurations() {
        conflict(trip(3, 1, "07:00", "21:00"), List.of(new MealSlot(1, 1, Meal.DINNER),
                new MealSlot(2, 3, Meal.LUNCH), new Order(3, 1, 2), new Order(4, 2, 3)), 1L, 2L, 3L, 4L);
        var trip = trip(2, 1, "09:00", "12:00");
        List<VisitRule> overlapping = List.of(hours(1, 1, "10:00", "11:00"),
                hours(2, 2, "09:30", "10:30"), new Order(3, 1, 2));
        assertThat(checked(trip, overlapping, Map.of()).exclusions()).hasSize(1);
        var longer = new ArrayList<>(overlapping);
        longer.add(new Stay(4, 1, 45));
        conflict(trip, longer, 1L, 2L, 3L, 4L);
    }

    @Test
    void fillsAGapAfterAnOrderBlockedGapAndCorrectsTheRequiredPenalty() {
        var trip = trip(2, 1, "09:00", "12:00");
        List<VisitRule> rules = List.of(hours(1, 1, "10:00", "11:00"), new Order(2, 1, 2),
                new Priority(3, 2, Preference.MUST_VISIT));
        var input = new PlanningInput(trip, rules, Map.of());
        var partial = new RoutePlan(trip, VisitRules.compile(input));
        partial.routes.getFirst().visits.add(trip.candidates().getFirst());
        partial.score = new RouteScoreCalculator().calculateScore(partial);
        assertThat(partial.score.mediumScore()).isEqualTo(-1);

        var filled = PLANNER.itinerary(partial);
        assertThat(filled.days().getFirst().stops()).containsExactly(
                stop(1, "10:00", "11:00"), stop(2, "11:00", "12:00"));
        assertThat(filled.exclusions()).isEmpty();
        assertThat(filled.score()).isEqualTo(new Score(0, 0, 0));
        assertThat(new PlanScorer().evaluate(input, filled).feasible()).isTrue();
    }

    @Test
    void reportsOnlyContradictingRuleIds() {
        var trip = trip(3, 2, "09:00", "20:00");
        var duration = new Stay(5, 1, 90);
        var lunch = new MealSlot(6, 1, Meal.LUNCH);
        var smaller = hours(7, 1, "13:00", "14:00");
        conflict(trip, List.of(duration, smaller), 5L, 7L);
        conflict(trip, List.of(lunch, hours(7, 1, "13:00", "15:00"), new Stay(5, 1, 150)), 5L, 7L);
        conflict(trip, List.of(duration, lunch, hours(8, 1, "15:00", "20:00")), 6L, 8L);
        conflict(trip, List.of(new Priority(9, 1, Preference.MUST_VISIT), duration, new Stay(10, 1, 80)), 5L, 10L);
        conflict(trip, List.of(new DayPin(1, 2, 1), new DayPin(2, 2, 2)), 1L, 2L);
        conflict(trip, List.of(new WeatherRequirement(1, 2, Weather.CLEAR),
                new WeatherRequirement(2, 2, Weather.RAIN)), 1L, 2L);
        conflict(trip, List.of(new DayPin(1, 2, 1), new DayPin(2, 3, 2), new Order(3, 3, 2)), 1L, 2L, 3L);
        conflict(trip, List.of(new Order(1, 1, 2), new Order(2, 2, 3), new Order(3, 3, 2)), 2L, 3L);
    }

    @Test
    void propagatesOnlyTheStrongestPredecessorThroughUnpinnedCards() {
        var trip = trip(5, 3, "09:00", "20:00");
        List<VisitRule> chain = List.of(new DayPin(1, 1, 3), new DayPin(2, 2, 1),
                new DayPin(3, 5, 2), new Order(4, 4, 5), new Order(5, 3, 4),
                new Order(6, 2, 3), new Order(7, 1, 3));
        conflict(trip, chain, 1L, 3L, 4L, 5L, 7L);
    }

    @Test
    void acceptsTheSamePinnedDayAtBothEndsOfAChain() {
        var trip = trip(3, 2, "09:00", "20:00");
        var result = checked(trip, List.of(new DayPin(1, 1, 2), new DayPin(2, 3, 2),
                new Order(3, 1, 2), new Order(4, 2, 3)), Map.of());
        assertThat(result.days().getLast().stops()).extracting(Stop::cardId).containsExactly(1L, 2L, 3L);
    }

    @Test
    void reportsCycleOnlyWithoutIncomingOrOutgoingBranches() {
        var trip = trip(5, 3, "09:00", "20:00");
        conflict(trip, List.of(new Order(1, 3, 4), new Order(2, 4, 5),
                new Order(3, 1, 2), new Order(4, 2, 3), new Order(5, 3, 2)), 4L, 5L);
    }

    @Test
    void solvesThirtyCardsWithDirectedTravelAndConditionsOverThreeDays() {
        var trip = trip(30, 3, "09:00", "21:00");
        var matrix = new HashMap<Long, Map<Long, Integer>>();
        for (long source = 0; source <= 30; source++) {
            var row = new HashMap<Long, Integer>();
            for (long target = 0; target <= 30; target++) {
                row.put(target, source < target ? 5 : 10);
            }
            matrix.put(source, row);
        }
        var routed = new Trip(DATE, 3, trip.activity(), 0, trip.candidates().stream()
                .map(c -> new Candidate(c.cardId(), c.category(), c.cardId(), c.hours())).toList(), matrix);
        var rules = new ArrayList<VisitRule>();
        for (long id = 1; id <= 30; id++) {
            rules.add(new Stay(id, id, 45));
            rules.add(new DayPin(id + 30, id, (int) ((id - 1) / 10 + 1)));
        }
        var result = checked(routed, rules, Map.of());
        assertThat(result.days()).hasSize(3).allSatisfy(day -> assertThat(day.stops()).hasSize(10));
        assertThat(result.exclusions()).isEmpty();
        assertThat(PLANNER.plan(new PlanningInput(routed, rules, Map.of()))).isEqualTo(result);
    }

    private Itinerary checked(Trip trip, List<VisitRule> rules, Map<LocalDate, Weather> weather) {
        var input = new PlanningInput(trip, rules, weather);
        var result = PLANNER.plan(input);
        var grade = new PlanScorer().evaluate(input, result);
        assertThat(grade.findings()).isEmpty();
        assertThat(grade.correctReasons()).isEqualTo(grade.excluded());
        assertThat(grade.score()).isEqualTo(result.score());
        return result;
    }

    private void conflict(Trip trip, List<VisitRule> rules, Long... ids) {
        var error = assertThrows(PlanConflictException.class,
                () -> PLANNER.plan(new PlanningInput(trip, rules, Map.of())));
        assertThat(error.constraintIds()).containsExactly(ids);
    }

    private Trip trip(int count, int days, String start, String end) {
        var window = window(start, end);
        var hours = new HashMap<LocalDate, List<Window>>();
        DATE.datesUntil(DATE.plusDays(days)).forEach(date -> hours.put(date, List.of(window)));
        var cards = LongStream.rangeClosed(1, count)
                .mapToObj(id -> new Candidate(id, "관광지", 1L, hours)).toList();
        return new Trip(DATE, days, window, 1, cards, Map.of());
    }

    private Window window(String start, String end) {
        return new Window(LocalTime.parse(start), LocalTime.parse(end));
    }

    private Stop stop(long card, String start, String end) {
        return new Stop(card, LocalTime.parse(start), LocalTime.parse(end), 0);
    }

    private VisitRule hours(long id, long card, String start, String end) {
        return new TimeWindow(id, card, window(start, end));
    }
}
