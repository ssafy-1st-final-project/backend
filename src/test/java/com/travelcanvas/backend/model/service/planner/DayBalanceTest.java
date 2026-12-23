package com.travelcanvas.backend.model.service.planner;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import com.travelcanvas.backend.model.service.eval.PlanScorer;
import com.travelcanvas.backend.model.service.planner.Itinerary.Stop;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;
import com.travelcanvas.backend.model.service.planner.Trip.Window;
import com.travelcanvas.backend.model.service.planner.VisitRule.DayPin;
import com.travelcanvas.backend.model.service.planner.VisitRule.Meal;
import com.travelcanvas.backend.model.service.planner.VisitRule.Stay;
import com.travelcanvas.backend.model.service.planner.VisitRule.TimeWindow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

@Timeout(10)
class DayBalanceTest {
    private static final ItineraryPlanner PLANNER = new ItineraryPlanner();

    @Test
    void splitsFourNearbyVisitsAcrossBothDaysAndRespectsTheRequestedDate() {
        var days = plan(10, List.of(new Stay(1, 1, 75), new TimeWindow(2, 2, Meal.LUNCH.window()),
                new DayPin(3, 3, 2))).days();

        assertThat(days).hasSize(2).allSatisfy(day -> assertThat(day.stops()).hasSize(2));
        assertThat(days.getLast().stops()).extracting(Stop::cardId).contains(3L);
    }

    @ParameterizedTest
    @CsvSource({"200,10", "60,80"})
    void balancesTimeRatherThanStopCountsWhenTotalTravelIsEqual(int firstStay, int firstLeg) {
        // 1번 단독 방문은 체류와 왕복을 합쳐 220분, 나머지 세 곳도 체류 180분과 이동 40분이다.
        var days = plan(firstLeg, List.of(new Stay(1, 1, firstStay), new DayPin(2, 1, 1))).days();

        assertThat(days.getFirst().stops()).extracting(Stop::cardId).containsExactly(1L);
        assertThat(days.getLast().stops()).extracting(Stop::cardId).containsExactlyInAnyOrder(2L, 3L, 4L);
    }

    @Test
    void leavesTheFirstDayEmptyWhenEveryVisitIsPinnedToTheSecond() {
        var result = plan(10, List.of(new DayPin(1, 1, 2), new DayPin(2, 2, 2),
                new DayPin(3, 3, 2), new DayPin(4, 4, 2)));

        assertThat(result.days().getFirst().stops()).isEmpty();
        assertThat(result.days().getFirst().returnTravelMin()).isZero();
        assertThat(result.days().getLast().stops()).hasSize(4);
        // 이동 50분, 활동량 290분에 116점, 빈 날 1일에 30점.
        assertThat(result.score().soft()).isEqualTo(-196);
    }

    @Test
    void doesNotChargeForMoreDaysThanVisits() {
        var base = nearbyTrip(10);
        var trip = new Trip(base.startDate(), 2, base.activity(), 0, List.of(base.candidates().getFirst()),
                base.travelMinutes());
        var result = PLANNER.plan(PlanningInput.baseline(trip));

        // 방문지가 한 곳뿐이면 이동 20분과 활동량 80분에 대한 8점만 차감한다.
        assertThat(result.score().soft()).isEqualTo(-28);
        assertThat(new PlanScorer().evaluate(trip, result).score()).isEqualTo(result.score());
    }

    @Test
    void addsRemainingVisitsToTheEmptyDayAndRecalculatesBothPenalties() {
        var input = PlanningInput.baseline(nearbyTrip(10));
        var partial = new RoutePlan(input.trip(), VisitRules.compile(input));
        partial.routes.getFirst().visits.addAll(input.trip().candidates().subList(0, 2));
        partial.score = new RouteScoreCalculator().calculateScore(partial);

        var filled = PLANNER.itinerary(partial);
        assertThat(filled.days()).allSatisfy(day -> assertThat(day.stops()).hasSize(2));
        assertThat(filled.days().getFirst().stops()).extracting(Stop::cardId).containsExactly(1L, 2L);
        // 하루 150분 중 이동 30분, 활동량 벌점 31점. 두 날 모두 배정해 빈 날 벌점은 사라진다.
        assertThat(filled.score().soft()).isEqualTo(-122);
        assertThat(new PlanScorer().evaluate(input, filled).score()).isEqualTo(filled.score());
    }

    @Test
    void keepsDistantNeighborsTogetherWhenAnotherRoundTripWouldTakeThreeHours() {
        var base = nearbyTrip(10);
        var trip = new Trip(base.startDate(), 2, base.activity(), 0, base.candidates().subList(0, 2),
                Map.of(0L, Map.of(1L, 90, 2L, 90), 1L, Map.of(0L, 90, 2L, 5), 2L, Map.of(0L, 90, 1L, 5)));
        var result = PLANNER.plan(PlanningInput.baseline(trip));

        assertThat(result.days()).extracting(day -> day.stops().size()).containsExactlyInAnyOrder(2, 0);
        assertThat(result.exclusions()).isEmpty();
        assertThat(new PlanScorer().evaluate(trip, result).score()).isEqualTo(result.score());
    }

    private Itinerary plan(int firstLeg, List<VisitRule> rules) {
        var input = new PlanningInput(nearbyTrip(firstLeg), rules, Map.of());
        var result = PLANNER.plan(input);
        var grade = new PlanScorer().evaluate(input, result);
        assertThat(grade.findings()).isEmpty();
        assertThat(grade.score()).isEqualTo(result.score());
        assertThat(result.exclusions()).isEmpty();
        return result;
    }

    /** 1번 장소와 오가는 구간만 바꾸고, 두 날을 모두 쓰면 총 이동시간이 같도록 한다. */
    private Trip nearbyTrip(int firstLeg) {
        var start = LocalDate.of(2027, 4, 5);
        var activity = new Window(LocalTime.of(9, 0), LocalTime.of(21, 0));
        var hours = Map.of(start, List.of(activity), start.plusDays(1), List.of(activity));
        var cards = LongStream.rangeClosed(1, 4).mapToObj(id -> new Candidate(id, "관광지", id, hours)).toList();
        var nearby = Map.of(0L, 10, 1L, firstLeg, 2L, 10, 3L, 10, 4L, 10);
        var first = Map.of(0L, firstLeg, 2L, firstLeg, 3L, firstLeg, 4L, firstLeg);
        return new Trip(start, 2, activity, 0, cards,
                Map.of(0L, nearby, 1L, first, 2L, nearby, 3L, nearby, 4L, nearby));
    }
}
