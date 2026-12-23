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
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

class SavedScheduleReviewTest {
    private static final String OLD_INPUT = "a8c0ee4d61b9328d9ba1a84b23de92087721a1eeb4634ad6be109e3d8bd17878";
    private static final String OLD_ANSWER = "8d41d275dc1966c99f2bdf4fc6bbf1b6f3810fce19b2476362504fde1f95277a";

    private final JsonMapper json = JsonMapper.builder().build();
    private final DevDataset data = new DevDataset(json);
    private final SavedScheduleReview review = new SavedScheduleReview(data, json, new ConstraintValidator(json),
            new PlanScorer());

    @Test
    void checksTheOriginalScheduleAndShowsBothGradesWithoutChangingTheArchive() {
        var item = previousItem();
        assertThat(item.inputHash()).isNotEqualTo(data.inputHash("dev09"));
        assertThat(item.answerHash()).isNotEqualTo(data.answerHash("dev09"));
        var original = Run.builder().items(List.of(item)).build();
        var before = json.writeValueAsString(original);
        var reviewed = review.supplement(original);
        var display = reviewed.items().getFirst();
        assertThat(display.inputHash()).isEqualTo(OLD_INPUT);
        assertThat(display.answerHash()).isEqualTo(OLD_ANSWER);
        assertThat(display.scheduleHash()).isEqualTo(item.scheduleHash());
        assertThat(display.detail().reconstructed()).isTrue();
        assertThat(display.detail().originalMetrics()).containsEntry("interpretation_f1", 5.0 / 6);
        assertThat(display.metrics()).containsEntry("interpretation_f1", 1.0).containsEntry("extra", 0.0)
                .containsEntry("missing", 0.0).containsEntry("achievable_satisfaction", 1.0);
        assertThat(display.detail().exclusions()).extracting(Benchmark.Exclusion::reasonCode)
                .containsExactly("WINDOW_CONFLICT", "WINDOW_CONFLICT", "NO_TIME", "NO_LOCATION");
        assertThat(display.detail().expected()).isEqualTo(display.detail().extracted());
        assertThat(display.detail().expected()).extracting(Benchmark.Rule::type).doesNotContain("MEAL_SLOT");
        assertThat(review.supplement(reviewed)).isSameAs(reviewed);
        assertThat(json.writeValueAsString(original)).isEqualTo(before);
    }

    @Test
    void acceptsCurrentHashesTogetherButNeverMixesTheTwoDatasetVersions() {
        var old = previousItem();
        var current = old.toBuilder().inputHash(data.inputHash("dev09")).answerHash(data.answerHash("dev09")).build();
        var run = Run.builder().items(List.of(current)).build();
        assertThat(review.supplement(run).items().getFirst().detail().reconstructed()).isTrue();
        for (var mixed : List.of(old.toBuilder().inputHash(current.inputHash()).build(),
                old.toBuilder().answerHash(current.answerHash()).build())) {
            var invalid = Run.builder().items(List.of(mixed)).build();
            assertThat(review.supplement(invalid)).isSameAs(invalid);
        }
    }

    @Test
    void anUnrelatedSubsequentDatasetEditInvalidatesTheMigration() {
        var changed = spy(data);
        when(changed.hash("dev09")).thenReturn(DevDataset.digest("modified"));
        assertThat(changed.matchesSavedHashes("dev09", OLD_INPUT, OLD_ANSWER)).isFalse();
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
                        .params(json.treeToValue(row, Condition.class).params()).build())
                .map(rule -> switch ((int) rule.cardId()) {
                    case 1 -> meal(1, "LUNCH");
                    case 3 -> meal(3, "BREAKFAST");
                    default -> rule;
                }).toList();
        var extracted = expected.stream().map(rule -> rule.cardId() == 2 && rule.type().equals("TIME_WINDOW")
                ? meal(2, "DINNER") : rule).toList();
        var visits = days.stream().flatMap(day -> day.stops().stream().map(stop -> Benchmark.Visit.builder()
                .date(day.date()).cardId(stop.cardId()).arriveAt(stop.arriveAt()).departAt(stop.departAt()).build()))
                .toList();
        var detail = Benchmark.Detail.builder().expected(expected).extracted(extracted).visits(visits).build();
        return Item.builder().status("COMPLETED").scenarioId("dev09").detail(detail)
                .inputHash(OLD_INPUT).answerHash(OLD_ANSWER)
                .scheduleHash(PlanAssessment.scheduleHash(json, plan))
                .metrics(Map.of("interpretation_f1", 5.0 / 6, "missing", 1.0, "extra", 1.0)).build();
    }

    private Benchmark.Rule meal(long cardId, String slot) {
        return Benchmark.Rule.builder().type("MEAL_SLOT").cardId(cardId).params(Map.of("slot", slot)).build();
    }
}
