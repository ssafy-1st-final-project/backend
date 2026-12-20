package com.travelcanvas.backend.model.service.constraint;

import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
    void leavesPreferenceMeaningToTheModel() {
        var input = List.of(new Input(1, "관광지", "산책 코스는 꼭 안 가도 돼", null));
        var proposal = new Condition("MUST_VISIT", 1, Map.of(), "꼭 안 가도 돼");
        assertThat(validate(List.of(proposal), input)).containsExactly(proposal);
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
        var rows = List.of(reversed, order(1, source.nameDesc()), order(2, "섭지코지는"),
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

    @Test
    void attributesOnlyConditionsAboutTheCurrentCard() {
        var source = new Input(1, "관광지", "우도는 첫날 오전. 여긴 둘째 날 오후", "섭지코지");
        var input = List.of(source, new Input(2, "관광지", null, "우도"));
        var secondDay = new Condition("DAY_PIN", 1, Map.of("day", 2), "둘째 날");
        var afternoon = new Condition("TIME_WINDOW", 1, Map.of("start", "12:00", "end", "17:00"), "오후");
        var raw = ConstraintModel.stub(json).call("", json.writeValueAsString(input));
        assertThat(validator.validate(raw.json(), input, 3)).containsExactlyInAnyOrder(secondDay, afternoon);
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
