package com.travelcanvas.backend.model.service.eval;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import com.travelcanvas.backend.model.service.benchmark.DevDataset;
import com.travelcanvas.backend.model.service.itinerary.VisitRuleMapper;
import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.Itinerary.Day;
import com.travelcanvas.backend.model.service.planner.Itinerary.Exclusion;
import com.travelcanvas.backend.model.service.planner.Itinerary.Reason;
import com.travelcanvas.backend.model.service.planner.Itinerary.Stop;
import com.travelcanvas.backend.model.service.planner.PlannerFixtures;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.VisitRule;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AchievableConditionsTest {
    private final DevDataset data = new DevDataset(JsonMapper.builder().build());

    @Test
    void onlyBothConditionsAtThePalaceFitTheOpeningHoursAndTravelTimes() {
        var input = truth("dev09");
        var farm = stop(5, "09:26", "10:26");
        var palace = stop(4, "12:00", "13:00");
        var plan = itinerary(input, List.of(farm), List.of(palace));

        assertThat(AchievableConditions.measure(input, plan)).contains(new AchievableConditions(2, 2));

        // 점심에 국수를 2시간 먹어도 저녁에 2시간 머물라는 요청을 부분 점수로 더하지 않는다.
        var lunch = itinerary(input, List.of(farm, stop(2, "12:00", "14:00")), List.of(palace));
        assertThat(ConditionSatisfaction.count(input, lunch)).isEqualTo(3);
        assertThat(AchievableConditions.measure(input, lunch)).contains(new AchievableConditions(2, 2));
    }

    @Test
    void shortMorningsPermitOnlyTwoVisitsAndOneAvoidance() {
        var input = truth("dev10");
        var first = List.of(stop(1, "09:09", "10:09"));
        var second = List.of(stop(2, "09:10", "10:10"));
        assertThat(AchievableConditions.measure(input, itinerary(input, first, second)))
                .contains(new AchievableConditions(3, 3));
        assertThat(AchievableConditions.measure(input, itinerary(input, first, List.of())))
                .contains(new AchievableConditions(2, 3));
    }

    @Test
    void mustVisitAndAvoidAreAlternativesAndAnInvalidVisitDoesNotEarnAvoidanceCredit() {
        var input = truth("dev07");
        var omitted = itinerary(input, List.of(), List.of());
        var visited = itinerary(input, List.of(stop(1, "09:07", "10:07")), List.of());
        var tooEarly = itinerary(input, List.of(stop(1, "09:00", "10:00")), List.of());
        var tooShort = itinerary(input, List.of(stop(1, "09:07", "09:37")), List.of());

        assertThat(AchievableConditions.measure(input, omitted)).contains(new AchievableConditions(2, 4));
        assertThat(AchievableConditions.measure(input, visited)).contains(new AchievableConditions(2, 4));
        assertThat(AchievableConditions.measure(input, tooEarly)).contains(new AchievableConditions(1, 4));
        assertThat(AchievableConditions.measure(input, tooShort)).contains(new AchievableConditions(1, 4));
    }

    @Test
    void orderRequiresTwoValidVisitsAndWeatherAppliesToTheActualDay() {
        var input = truth("dev02");
        var beach = stop(2, "09:10", "10:10");
        var lunch = stop(3, "11:00", "12:00");
        var clearOnly = stop(1, "13:00", "14:00");
        var correct = itinerary(input, List.of(beach), List.of(lunch, clearOnly));
        var reversed = itinerary(input, List.of(lunch, clearOnly), List.of(beach));
        var invalid = itinerary(input, List.of(beach), List.of(stop(3, "11:00", "11:30")));

        assertThat(AchievableConditions.measure(input, correct)).contains(new AchievableConditions(3, 4));
        assertThat(AchievableConditions.measure(input, reversed)).contains(new AchievableConditions(1, 4));
        assertThat(AchievableConditions.measure(input, invalid)).contains(new AchievableConditions(0, 4));
    }

    @Test
    void contradictoryDayPinsAreUnmeasurableEvenWhenTheModelMissedOneAndProducedAPlan() {
        var input = truth("dev11");
        assertThat(AchievableConditions.measure(input, itinerary(input, List.of(), List.of()))).isEmpty();
    }

    @Test
    void returnToLodgingMustFitAndZeroPossibleIsDistinctFromConflictingTruth() {
        List<VisitRule> rules = List.of(new VisitRule.Stay(1, 101, 60));
        var exact = new PlanningInput(PlannerFixtures.singleVisit(20), rules, Map.of());
        var late = new PlanningInput(PlannerFixtures.singleVisit(21), rules, Map.of());
        var day = new Day(exact.trip().startDate(), List.of(stop(101, "09:10", "10:10")), 20);
        var plan = new Itinerary(List.of(day), List.of(), null);

        assertThat(AchievableConditions.measure(exact, plan)).contains(new AchievableConditions(1, 1));
        assertThat(AchievableConditions.measure(late, plan)).contains(new AchievableConditions(0, 0));
        assertThat(AchievableConditions.measure(PlanningInput.baseline(exact.trip()), plan))
                .contains(new AchievableConditions(0, 0));
    }

    @Test
    void skipsExponentialSearchForOversizedCandidateSets() {
        var trip = PlannerFixtures.singleVisit(20);
        var card = trip.candidates().getFirst();
        var cards = IntStream.range(0, 30)
                .mapToObj(i -> new Trip.Candidate(i, card.category(), card.placeId(), card.hours())).toList();
        var large = new Trip(trip.startDate(), 1, trip.activity(), trip.lodgingId(), cards, trip.travelMinutes());
        var plan = new Itinerary(List.of(), List.of(), null);
        assertThat(AchievableConditions.measure(PlanningInput.baseline(large), plan)).isEmpty();
    }

    private PlanningInput truth(String id) {
        var scenario = data.scenario(id);
        var rules = new ArrayList<VisitRule>();
        for (var row : data.answers(id).constraints()) {
            String type = row.required("type").asString();
            if (!"UNSUPPORTED".equals(type)) {
                rules.add(VisitRuleMapper.from(rules.size() + 1L, row.required("cardId").asLong(), type,
                        row.required("params")));
            }
        }
        return new PlanningInput(scenario.trip(), rules, scenario.weather());
    }

    private Stop stop(long id, String start, String end) {
        return new Stop(id, LocalTime.parse(start), LocalTime.parse(end), 0);
    }

    /** 저장된 방문 시각만 사용한다. 실제 이동시간은 정답 입력의 행렬로 계산한다. */
    private Itinerary itinerary(PlanningInput input, List<Stop> first, List<Stop> second) {
        var date = input.trip().startDate();
        var days = List.of(new Day(date, first, 0), new Day(date.plusDays(1), second, 0));
        var visited = days.stream().flatMap(day -> day.stops().stream()).map(Stop::cardId).toList();
        var excluded = input.trip().candidates().stream().filter(card -> !visited.contains(card.cardId()))
                .map(card -> new Exclusion(card.cardId(), Reason.NO_TIME)).toList();
        return new Itinerary(days, excluded, null);
    }
}
