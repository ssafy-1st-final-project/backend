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
    void checksTheQuoteForPreferencesAndWeatherAndRequiresMatchingTimeValuesForMeals() {
        var input = List.of(new Input(1, "관광지", "비 오면 꼭 안 가도 돼. 점심은 여기", null));
        var visit = new Condition("MUST_VISIT", 1, Map.of(), "꼭");
        var weather = new Condition("WEATHER", 1, Map.of("weather", "CLEAR"), "비 오면");
        var meal = new Condition("MEAL_SLOT", 1, Map.of("slot", "DINNER"), "점심은");
        var invented = new Condition("MEAL_SLOT", 1, Map.of("slot", "LUNCH"), "점심 식사");
        var evening = new Condition("TIME_WINDOW", 1, Map.of("start", "17:00", "end", "21:00"), "점심은");
        assertThat(validate(List.of(visit, weather, meal, invented, evening), input)).containsExactly(visit, weather);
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
        var ungrounded = new Condition("TIME_WINDOW", 1, lunch.params(), "먹자");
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

    @Test
    void rejectsPartialNumbersAndIncorrectUnitsInsideTheOriginalQuote() {
        var source = new Input(1, "체험", "11일차 1시간 30분", null);
        var duration = new Condition("DURATION", 1, Map.of("minutes", 90), "1시간 30분");
        var day = new Condition("DAY_PIN", 1, Map.of("day", 11), "11일차");
        var rows = List.of(day, duration,
                new Condition("DAY_PIN", 1, Map.of("day", 1), "1일차"),
                new Condition("DURATION", 1, Map.of("minutes", 30), "30분"),
                new Condition("DURATION", 1, Map.of("minutes", 60), "1시간"),
                new Condition("DURATION", 1, Map.of("minutes", 30), "1시간 30분"));
        assertThat(validator.validate(json.writeValueAsString(Map.of("constraints", rows)), List.of(source), 11))
                .containsExactly(day, duration);
    }

    @ParameterizedTest
    @ValueSource(strings = {"이동 2시간", "대기 2시간", "체류 2시간"})
    void checksTheConversionWithoutReinterpretingTheActivity(String text) {
        var card = new Input(1, "체험", text, null);
        var proposed = new Condition("DURATION", 1, Map.of("minutes", 120), "2시간");
        var wrong = new Condition("DURATION", 1, Map.of("minutes", 180), "2시간");
        var missingUnit = new Condition("DURATION", 1, Map.of("minutes", 120), "2");
        assertThat(validate(List.of(wrong, missingUnit, proposed), List.of(card))).containsExactly(proposed);
    }

    @Test
    void clockMinutesAreNotAnElapsedDuration() {
        var input = List.of(new Input(1, "체험", "오후 2시 30분", null));
        assertThat(validate(List.of(new Condition("DURATION", 1, Map.of("minutes", 30), "30분")), input)).isEmpty();
    }

    @Test
    void leavesAlternativesToTheModelAndChecksTheQuotedDay() {
        var input = List.of(new Input(1, "관광지", "첫날 말고 둘째 날 또는 셋째 날에 가자", null));
        var first = new Condition("DAY_PIN", 1, Map.of("day", 1), "첫날 말고");
        var wrong = new Condition("DAY_PIN", 1, Map.of("day", 2), "셋째 날");
        var choice = new Condition("UNSUPPORTED", 1, Map.of(), "둘째 날 또는 셋째 날");
        assertThat(validate(List.of(first, wrong, choice), input)).containsExactly(first, choice);
    }

    @ParameterizedTest
    @CsvSource({"1.5시간, 90, 5시간, 300", "1시간 반, 90, 1시간, 60", "0.75시간, 45, 75시간, 4500"})
    void requiresTheEntireNumberAndUnitForFractionalHours(String span, int minutes, String part, int wrong) {
        var input = List.of(new Input(1, "체험", span + " 체류", null));
        var stay = new Condition("DURATION", 1, Map.of("minutes", minutes), span);
        var partial = new Condition("DURATION", 1, Map.of("minutes", minutes), part);
        var incorrect = new Condition("DURATION", 1, Map.of("minutes", wrong), span);
        assertThat(validate(List.of(partial, incorrect, stay), input)).containsExactly(stay);
    }

    @ParameterizedTest
    @CsvSource({"0.01시간, 1", "24시간 반, 1470", "12345678901234567890.5시간, 300", "1.5분, 5"})
    void rejectsInexactOrOutOfRangeDurations(String span, int minutes) {
        var input = List.of(new Input(1, "체험", span, null));
        var proposed = new Condition("DURATION", 1, Map.of("minutes", minutes), span);
        assertThat(validate(List.of(proposed), input)).isEmpty();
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
