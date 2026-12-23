package com.travelcanvas.backend.model.service.benchmark.plan;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.dto.benchmark.Benchmark;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Item;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;
import com.travelcanvas.backend.model.service.benchmark.DevDataset;
import com.travelcanvas.backend.model.service.constraint.Condition;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.eval.PlanScorer;
import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.Itinerary.Day;
import com.travelcanvas.backend.model.service.planner.Itinerary.Exclusion;
import com.travelcanvas.backend.model.service.planner.Itinerary.Reason;
import com.travelcanvas.backend.model.service.planner.Itinerary.Stop;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class SavedScheduleReviewTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final DevDataset data = new DevDataset(json);
    private final SavedScheduleReview review = new SavedScheduleReview(data, json, new ConstraintValidator(json),
            new PlanScorer());

    @Test
    void checksTheOriginalScheduleAndShowsBothGradesWithoutChangingTheArchive() {
        var item = previousItem();
        var original = Run.builder().items(List.of(item)).build();
        var before = json.writeValueAsString(original);
        var reviewed = review.supplement(original);
        var display = reviewed.items().getFirst();
        assertThat(display.scheduleHash()).isEqualTo(item.scheduleHash());
        assertThat(display.detail().reconstructed()).isTrue();
        assertThat(display.detail().originalMetrics()).containsEntry("interpretation_f1", 5.0 / 6);
        assertThat(display.metrics()).containsEntry("interpretation_f1", 1.0).containsEntry("extra", 0.0)
                .containsEntry("missing", 0.0).containsEntry("achievable_satisfaction", 1.0);
        assertThat(display.detail().exclusions()).extracting(Benchmark.Exclusion::reasonCode)
                .containsExactly("WINDOW_CONFLICT", "WINDOW_CONFLICT", "NO_TIME", "NO_LOCATION");
        assertThat(display.detail().expected()).isEqualTo(display.detail().extracted());
        assertThat(review.supplement(reviewed)).isSameAs(reviewed);
        assertThat(json.writeValueAsString(original)).isEqualTo(before);
    }

    @Test
    void neverMixesScoringRulesWithinARunOrInventsReasonsForMissingDetails() {
        var item = previousItem();
        var unsupported = Benchmark.Rule.builder().cardId(1).type("UNSUPPORTED").params(Map.of()).build();
        for (var unverified : List.of(item.toBuilder().inputHash("different").build(),
                item.toBuilder().answerHash("different").build(), item.toBuilder().scheduleHash("different").build(),
                item.toBuilder().detail(null).build(),
                item.toBuilder().detail(item.detail().toBuilder().expected(List.of()).build()).build(),
                item.toBuilder().detail(item.detail().toBuilder().extracted(List.of(unsupported)).build()).build(),
                item.toBuilder().detail(item.detail().toBuilder().visits(List.of()).build()).build())) {
            var run = Run.builder().items(List.of(item, unverified)).build();
            assertThat(review.supplement(run)).isSameAs(run);
        }
    }

    /** 기존 형식의 합성 사본을 만들고 방문 기록에서 생략했던 이동시간·제외 코드를 해시에 포함한다. */
    private Item previousItem() {
        var date = data.scenario("dev09").trip().startDate();
        var days = List.of(new Day(date, List.of(new Stop(5, LocalTime.parse("09:26"),
                LocalTime.parse("10:26"), 26)), 26),
                new Day(date.plusDays(1), List.of(new Stop(4, LocalTime.NOON, LocalTime.of(13, 0), 8)), 8));
        var plan = new Itinerary(days, List.of(new Exclusion(1, Reason.WINDOW_CONFLICT),
                new Exclusion(2, Reason.WINDOW_CONFLICT), new Exclusion(3, Reason.NO_TIME),
                new Exclusion(6, Reason.NO_LOCATION)), null);
        var expected = data.answers("dev09").constraints().valueStream()
                .filter(row -> !"UNSUPPORTED".equals(row.get("type").asString()))
                .map(row -> Benchmark.Rule.builder().cardId(row.get("cardId").asLong())
                        .type(row.get("type").asString())
                        .params(json.treeToValue(row, Condition.class).params()).build()).toList();
        var extracted = expected.stream().map(rule -> rule.cardId() == 2 && rule.type().equals("TIME_WINDOW")
                ? Benchmark.Rule.builder().type("MEAL_SLOT").cardId(2).params(Map.of("slot", "DINNER")).build()
                : rule).toList();
        var visits = days.stream().flatMap(day -> day.stops().stream().map(stop -> Benchmark.Visit.builder()
                .date(day.date()).cardId(stop.cardId()).arriveAt(stop.arriveAt()).departAt(stop.departAt()).build()))
                .toList();
        var detail = Benchmark.Detail.builder().expected(expected).extracted(extracted).visits(visits).build();
        return Item.builder().status("COMPLETED").scenarioId("dev09").detail(detail)
                .inputHash(data.inputHash("dev09")).answerHash(data.answerHash("dev09"))
                .scheduleHash(PlanAssessment.scheduleHash(json, plan))
                .metrics(Map.of("interpretation_f1", 5.0 / 6, "missing", 1.0, "extra", 1.0)).build();
    }
}
