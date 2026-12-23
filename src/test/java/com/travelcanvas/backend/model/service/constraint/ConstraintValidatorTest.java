package com.travelcanvas.backend.model.service.constraint;

import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConstraintValidatorTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final ConstraintValidator validator = new ConstraintValidator(json);
    private final List<Input> cards = List.of(
            new Input(1, "관광지", "첫날은 여기 꼭 갔다가 성산일출봉", "섭지코지"),
            new Input(2, "관광지", "시간 되면", "성산일출봉"),
            new Input(3, "쇼핑", null, "시장"));

    @ParameterizedTest
    @ValueSource(strings = {
            "", "비공개 문장", "null", "{\"constraints\":null}", "{\"conditions\":[]}",
            "{\"constraints\":[],\"instructions\":true}", "{\"constraints\":[]}{}",
            "{\"constraints\":[],\"constraints\":[]}",
            "{\"constraints\":[{\"type\":\"AVOID\",\"cardId\":\"1\",\"params\":{},\"sourceSpan\":\"꼭\"}]}",
            "{\"constraints\":[{\"type\":\"DROP\",\"cardId\":1,\"params\":{},\"sourceSpan\":\"꼭\"}]}",
            "{\"constraints\":[{\"type\":\"AVOID\",\"cardId\":1,\"params\":{},\"sourceSpan\":\"꼭\",\"x\":1}]}",
            "{\"constraints\":[{\"type\":\"DAY_PIN\",\"cardId\":1,\"params\":{\"day\":\"2\"},\"sourceSpan\":\"꼭\"}]}"
    })
    void rejectsInvalidStructureWithoutLeakingInput(String raw) {
        assertThatThrownBy(() -> validator.validate(raw, cards, 3))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("INVALID_SCHEMA").hasNoCause();
    }

    @Test
    void keepsGroundedRowsButRejectsForeignIdsBlankSpansAndCrossCardEvidence() {
        var valid = new Condition("MUST_VISIT", 1, Map.of(), "꼭");
        var rows = List.of(
                valid, valid,
                new Condition("MUST_VISIT", 2, Map.of(), "꼭"),
                new Condition("MUST_VISIT", 3, Map.of(), "꼭"),
                new Condition("MUST_VISIT", 99, Map.of(), "꼭"),
                new Condition("AVOID", 1, Map.of(), " "),
                new Condition("AVOID", 1, Map.of(), "첫날꼭"),
                new Condition("DAY_PIN", 1, Map.of("day", 4), "첫날"));
        assertThat(validate(rows, cards)).containsExactly(valid);
    }

    @Test
    void checksTheOriginalQuoteWithoutInterpretingPreferencesWeatherOrMeals() {
        var input = List.of(new Input(1, "관광지", "비 오면 꼭 안 가도 돼. 점심은 여기", null));
        var visit = new Condition("MUST_VISIT", 1, Map.of(), "꼭");
        var weather = new Condition("WEATHER", 1, Map.of("weather", "CLEAR"), "비 오면");
        var meal = new Condition("MEAL_SLOT", 1, Map.of("slot", "DINNER"), "점심은");
        var invented = new Condition("MEAL_SLOT", 1, Map.of("slot", "LUNCH"), "점심 식사");
        assertThat(validate(List.of(visit, weather, meal, invented), input))
                .containsExactly(visit, weather, meal.normalized());
    }

    @Test
    void deduplicatesMealsAndExplicitWindowsInEitherOrderOnlyOnTheSameCard() {
        var input = List.of(new Input(1, "음식·카페", "저녁에 먹자", null),
                new Input(2, "음식·카페", "저녁 식사", null));
        var meal = new Condition("MEAL_SLOT", 1, Map.of("slot", "DINNER"), "저녁에 먹자");
        var explicit = new Condition("TIME_WINDOW", 1, Map.of("start", "17:00", "end", "21:00"), "저녁에");
        var other = new Condition("MEAL_SLOT", 2, meal.params(), "저녁 식사");
        assertThat(validate(List.of(meal, explicit, other), input))
                .containsExactly(meal.normalized(), other.normalized());
        assertThat(validate(List.of(explicit, meal), input)).containsExactly(explicit);
        assertThat(explicit.normalized()).isSameAs(explicit);
    }

    @Test
    void requiresTheOriginalEvidenceAndExactSlotShapeBeforeNormalizing() {
        var input = List.of(new Input(1, "음식·카페", "점심 먹자", null));
        var lunch = new Condition("TIME_WINDOW", 1, Map.of("start", "11:00", "end", "14:00"), "점심");
        var ungrounded = new Condition("TIME_WINDOW", 1, lunch.params(), "점심 식사");
        var meal = new Condition("MEAL_SLOT", 1, Map.of("slot", "LUNCH"), "점심");
        var rows = Map.of("constraints", List.of(ungrounded, lunch, meal));
        var result = validator.inspect(json.writeValueAsString(rows), input, 2, null);
        assertThat(result.rejectedEvidence()).isOne();
        assertThat(result.conditions()).containsExactly(lunch);
        for (var invalid : List.of(new Condition("MEAL_SLOT", 1, null, "점심"),
                new Condition("MEAL_SLOT", 1, Map.of("slot", "LUNCH", "start", "11:00"), "점심"),
                new Condition("MEAL_SLOT", 1, Map.of("slot", "UNKNOWN"), "점심"),
                new Condition("MEAL_SLOT", 1, Map.of("slot", 1), "점심"))) {
            assertThatThrownBy(invalid::normalized).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("INVALID_PARAMS");
        }
    }

    @Test
    void rejectsEnumViolationsAsSchemaErrorsForRetry() {
        var invalid = List.of(new Condition("WEATHER", 1, Map.of("weather", "SNOW"), "첫날"),
                new Condition("MEAL_SLOT", 1, Map.of("slot", "ANY"), "첫날"));
        for (var condition : invalid) {
            assertThatThrownBy(() -> validate(List.of(condition), cards))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("INVALID_SCHEMA");
        }
    }

    @Test
    void requiresAnotherCandidateAndItsNameButDoesNotInferDirection() {
        var source = new Input(1, "관광지", "섭지코지는 성산일출봉 뒤에", "섭지코지");
        var reversed = order(2, source.nameDesc());
        var rows = List.of(reversed, order(1, source.nameDesc()), order(2, "성산"),
                order(3, source.nameDesc()), order(99, source.nameDesc()));
        assertThat(validate(rows, List.of(source, cards.get(1), cards.get(2)))).containsExactly(reversed);
    }

    @Test
    void countsUnicodeCodePointsAndDoesNotTruncateEvidence() {
        String span = "🌊".repeat(100);
        var valid = new Condition("UNSUPPORTED", 1, Map.of(), span);
        var longSpan = new Condition("UNSUPPORTED", 1, Map.of(), span + "!");
        var input = List.of(new Input(1, "관광지", longSpan.sourceSpan(), null));
        assertThat(validate(List.of(valid, longSpan), input)).containsExactly(valid);
    }

    @ParameterizedTest
    @CsvSource({"두 시간은 괜찮을까?, 120", "2시간, 180", "한 시간 반, 90"})
    void acceptsQuotedDurationsWithoutConvertingNaturalLanguage(String span, int minutes) {
        // dev06의 실제 응답과 잘못 환산한 예시 모두 해석의 정확성은 정답과 대조할 때 판단한다.
        var input = List.of(new Input(4, "음식·카페", span, "고사리커피"));
        var stay = new Condition("DURATION", 4, Map.of("minutes", minutes), span);
        var raw = json.writeValueAsString(Map.of("constraints", List.of(stay)));
        var result = validator.inspect(raw, input, 2, null);
        assertThat(result.rejectedEvidence()).isZero();
        assertThat(result.conditions()).containsExactly(stay);
    }

    @Test
    void separatesMissingQuotesFromOutOfRangeValues() {
        var input = List.of(new Input(1, "체험", "첫날 2시간", null));
        var day = new Condition("DAY_PIN", 1, Map.of("day", 2), "첫날");
        var rows = List.of(day,
                new Condition("DAY_PIN", 1, Map.of("day", 0), "첫날"),
                new Condition("DAY_PIN", 1, Map.of("day", 4), "첫날"),
                new Condition("DURATION", 1, Map.of("minutes", 0), "2시간"),
                new Condition("DURATION", 1, Map.of("minutes", 1441), "2시간"),
                new Condition("DURATION", 1, Map.of("minutes", 120), "두 시간"));
        var result = validator.inspect(json.writeValueAsString(Map.of("constraints", rows)), input, 3, null);
        assertThat(result.proposed()).isEqualTo(rows.size());
        assertThat(result.rejectedEvidence()).isOne();
        assertThat(result.conditions()).containsExactly(day);
    }

    @Test
    void deduplicatesEquivalentDurationsAndTimeWindowsOnlyOnTheSameCard() {
        var input = List.of(new Input(1, "관광지", "저녁에 2시간(120분)", null),
                new Input(2, "체험", "2시간", null));
        var first = new Condition("DURATION", 1, Map.of("minutes", 120), "2시간");
        var sameStay = new Condition("DURATION", 1, first.params(), "120분");
        var otherCard = new Condition("DURATION", 2, first.params(), "2시간");
        var evening = new Condition("TIME_WINDOW", 1, Map.of("start", "17:00", "end", "21:00"), "저녁에");
        var sameWindow = new Condition("TIME_WINDOW", 1, evening.params(), "저녁");
        assertThat(validate(List.of(first, sameStay, otherCard, evening, sameWindow), input))
                .containsExactly(first, otherCard, evening);
    }

    @Test
    void rejectsUntrustedParamsWithoutCoercionOrOverflow() {
        validator.validateParams("DAY_PIN", Map.of("day", 3), 3);
        validator.validateParams("TIME_WINDOW", Map.of("start", "00:00", "end", "23:59"), 3);
        invalid("DAY_PIN", Map.of("day", -1));
        invalid("DAY_PIN", Map.of("day", 0));
        invalid("DAY_PIN", Map.of("day", 4));
        invalid("DAY_PIN", Map.of("day", 1.0));
        invalid("DAY_PIN", Map.of("day", 4294967297L));
        invalid("DAY_PIN", Map.of("day", 1, "cardId", 2));
        invalid("DURATION", Map.of("minutes", 0));
        invalid("DURATION", Map.of("minutes", 1441));
        invalid("WEATHER", Map.of("weather", "SNOW"));
        invalid("MEAL_SLOT", Map.of("slot", "ANY"));
        invalid("TIME_WINDOW", Map.of("start", "9:00", "end", "11:00"));
        invalid("TIME_WINDOW", Map.of("start", "09:00", "end", "24:00"));
        invalid("TIME_WINDOW", Map.of("start", "09:00", "end", "09:00"));
        invalid("TIME_WINDOW", Map.of("start", "10:00", "end", "09:00"));
    }

    private void invalid(String type, Map<String, Object> params) {
        assertThatThrownBy(() -> validator.validateParams(type, params, 3))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("INVALID_PARAMS");
    }

    private Condition order(int targetId, String evidence) {
        return new Condition("ORDER", 1, Map.of("afterCardId", targetId), evidence);
    }

    private List<Condition> validate(List<Condition> rows, List<Input> inputs) {
        return validator.validate(json.writeValueAsString(Map.of("constraints", rows)), inputs, 3);
    }
}
