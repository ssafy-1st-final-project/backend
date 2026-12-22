package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.service.constraint.Condition;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.Trip;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DevDatasetTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final DevDataset dataset = new DevDataset(json);

    @Test
    void permitsOnlyExplicitSyntheticDevInputs() {
        assertThatThrownBy(() -> dataset.scenario("../dev01")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> dataset.answers("dev21")).isInstanceOf(IllegalArgumentException.class);
        assertThat(dataset.scenarios()).hasSize(20).extracting(DevScenario::id).doesNotHaveDuplicates();
        assertThat(dataset.inputHash("dev01")).hasSize(64).isNotEqualTo(dataset.hash("dev01"));
    }

    @Test
    void validatesEveryCardCandidateLabelAndResponseBeforeEvaluation() throws IOException {
        var mapping = json.readTree(new ClassPathResource("eval/datasets/dev/answers/regions.json")
                .getContentAsByteArray());
        assertThat(mapping.required("status").asString()).isEqualTo("DRAFT");
        var regions = new HashMap<String, String>();
        mapping.required("regions").properties().forEach(entry -> entry.getValue().forEach(name ->
                assertThat(regions.put(name.asString(), entry.getKey())).isNull()));
        for (var scenario : dataset.scenarios()) {
            var answers = dataset.answers(scenario.id());
            assertThat(answers.status()).isEqualTo("DRAFT");
            assertThat(scenario.members()).isBetween(2, 4);
            assertThat(scenario.cards()).hasSizeBetween(12, 30)
                    .anyMatch(card -> card.placeId() == null && card.nameDesc() == null)
                    .anyMatch(card -> card.placeId() != null).anyMatch(card -> card.placeId() == null);
            var cards = scenario.cards().stream().collect(Collectors.toMap(Card::cardId, card -> card));
            assertThat(answers.labels().keySet()).containsExactlyInAnyOrderElementsOf(cards.keySet());
            answers.labels().forEach((id, label) -> {
                assertThat(label.region()).isIn(regions.values());
                assertThat(label.theme()).isIn("자연·풍경", "문화·역사", "맛집", "카페·디저트",
                        "체험·액티비티", "쇼핑", "숙박", "UNCLASSIFIED");
                if (cards.get(id).placeId() != null) {
                    assertThat(regions.get(cards.get(id).placeName())).isEqualTo(label.region());
                }
            });
            checkTrip(scenario, answers, cards);
        }
    }

    private void checkTrip(DevScenario scenario, DevAnswers answers, Map<Long, Card> cards) {
        var trip = scenario.trip();
        assertThat(trip.dayCount()).isBetween(2, 3);
        var days = trip.startDate().datesUntil(trip.startDate().plusDays(trip.dayCount())).toList();
        assertThat(scenario.weather().keySet()).containsExactlyInAnyOrderElementsOf(days);
        var ids = trip.candidates().stream().map(Trip.Candidate::cardId).collect(Collectors.toSet());
        assertThat(ids).containsAll(answers.exclusions().keySet());
        assertThat(ids).containsExactlyInAnyOrderElementsOf(scenario.texts().keySet());
        answers.exclusions().values().forEach(Itinerary.Reason::valueOf);
        var inputs = trip.candidates().stream().map(candidate -> {
            var card = cards.get(candidate.cardId());
            assertThat(card.category()).isNotEqualTo("숙소").isEqualTo(candidate.category());
            assertThat(card.placeId()).isEqualTo(candidate.placeId());
            if (card.placeId() == null) {
                assertThat(answers.exclusions()).containsEntry(card.cardId(), "NO_LOCATION");
            } else {
                assertThat(candidate.hours().keySet()).containsExactlyInAnyOrderElementsOf(days);
            }
            return new Input(card.cardId(), card.category(), card.nameDesc(), card.placeName());
        }).toList();
        validateAnswers(scenario.id(), inputs, trip.dayCount(), answers.constraints());
        validate(scenario.id(), inputs, trip.dayCount(), scenario.fixedResponse().required("constraints"));
        var plan = json.treeToValue(scenario.fixedPlan(), Schedule.class);
        assertThat(plan.days()).extracting(Itinerary.Day::date).containsExactlyElementsOf(days);
        var stops = plan.days().stream().flatMap(day -> day.stops().stream())
                .map(Itinerary.Stop::cardId).collect(Collectors.toList());
        plan.exclusions().forEach(item -> stops.add(item.cardId()));
        assertThat(stops).containsExactlyInAnyOrderElementsOf(ids);
    }

    /** 정답은 실제 일차를 쓰고 모델만 마지막 날에 -1을 쓴다. 변환 후 모든 필드가 같아야 한다. */
    private void validateAnswers(String id, List<Input> inputs, int days, JsonNode rows) {
        var validator = new ConstraintValidator(json);
        var expected = rows.valueStream().map(row -> json.treeToValue(row, Condition.class)).toList();
        assertThat(expected).doesNotHaveDuplicates();
        for (var condition : expected) {
            var raw = json.writeValueAsString(Map.of("constraints", List.of(condition)));
            var accepted = validator.validate(raw, inputs, days);
            if (accepted.isEmpty() && condition.type().equals("DAY_PIN")
                    && condition.params().equals(Map.of("day", days))) {
                var last = new Condition("DAY_PIN", condition.cardId(), Map.of("day", -1), condition.sourceSpan());
                accepted = validator.validate(json.writeValueAsString(Map.of("constraints", List.of(last))),
                        inputs, days);
            }
            assertThat(accepted).as(id).containsExactly(condition);
        }
    }

    private void validate(String id, List<Input> inputs, int days, JsonNode rows) {
        var raw = json.writeValueAsString(Map.of("constraints", rows));
        assertThat(new ConstraintValidator(json).validate(raw, inputs, days)).as(id).hasSize(rows.size());
    }

    private record Schedule(List<Itinerary.Day> days, List<Itinerary.Exclusion> exclusions) {
    }
}
