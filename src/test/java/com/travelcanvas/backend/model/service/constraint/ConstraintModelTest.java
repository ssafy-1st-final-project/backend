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

class ConstraintModelTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void fingerprintsThePromptAndDeclaresAllConditionTypes() throws Exception {
        var prompt = new ConstraintPrompt();
        assertThat(prompt.hash(prompt.system)).matches("[0-9a-f]{64}")
                .isNotEqualTo(prompt.hash(prompt.system + "\n다시 확인한다."));
        assertThat(json.readTree(prompt.schema).at("/properties/constraints/items/properties/type/enum").size())
                .isEqualTo(10);
    }

    @Test
    void stubExercisesEveryConditionAndResolvesLastDayLocally() {
        var cards = List.of(
                new Input(1, "음식·카페", "공항 근처 흑돼지, 저녁에", "제주식당"),
                new Input(2, "관광지", "마지막 날에 무조건 1시간 30분 갔다가 제주식당", "도두봉"),
                new Input(3, "쇼핑", "시간 되면", null),
                new Input(4, "체험", "난 여기 별로", null),
                new Input(5, "관광지", "비 오면 여기", null),
                new Input(6, "음식·카페", "점심은 여기", null),
                new Input(7, "기타", "분위기 좋을 때", null),
                new Input(8, "기타", null, null));
        assertThat(interpret(cards)).containsExactlyInAnyOrder(
                new Condition("TIME_WINDOW", 1, Map.of("start", "17:00", "end", "21:00"), "저녁에"),
                new Condition("DAY_PIN", 2, Map.of("day", 3), "마지막 날"),
                new Condition("MUST_VISIT", 2, Map.of(), "무조건"),
                new Condition("DURATION", 2, Map.of("minutes", 90), "1시간 30분"),
                new Condition("ORDER", 2, Map.of("afterCardId", 1), "갔다가 제주식당"),
                new Condition("NICE_TO_HAVE", 3, Map.of(), "시간 되면"),
                new Condition("AVOID", 4, Map.of(), "별로"),
                new Condition("WEATHER", 5, Map.of("weather", "RAIN"), "비 오면"),
                new Condition("MEAL_SLOT", 6, Map.of("slot", "LUNCH"), "점심은"),
                new Condition("UNSUPPORTED", 7, Map.of(), "분위기 좋을 때"));
    }

    @Test
    void stubNamesOnlyTheCompleteUnambiguousOrderTarget() {
        var source = new Input(1, "관광지", "여기 갔다가 성산일출봉", "섭지코지");
        var shortName = new Input(2, "관광지", "성산", "성산");
        var fullName = new Input(3, "관광지", "성산일출봉", "성산일출봉");
        var cards = List.of(source, shortName, fullName);
        var answer = new StubConstraintModel(json).call("", json.writeValueAsString(cards));
        var rows = json.readTree(answer.json()).get("constraints");
        assertThat(rows.size()).isOne();
        assertThat(json.treeToValue(rows.get(0), Condition.class))
                .isEqualTo(new Condition("ORDER", 1, Map.of("afterCardId", 3), "갔다가 성산일출봉"));
        assertThat(interpret(cards)).hasSize(1);
        var duplicate = new Input(4, "관광지", null, "성산일출봉");
        assertThat(interpret(List.of(source, shortName, fullName, duplicate))).isEmpty();
    }

    @Test
    void keepsPreferenceCuesWithoutInventingPreferencesFromNamesOrNegations() {
        var cards = List.of(
                new Input(1, "관광지", "성산일출봉", "성산일출봉"),
                new Input(2, "관광지", "꼭 안 가도 돼", null),
                new Input(3, "관광지", "여긴 필수 코스", null),
                new Input(4, "관광지", "시간이 남으면", null),
                new Input(5, "관광지", "꼭 가지 말자", null),
                new Input(6, "관광지", "꼭 안 가도 돼. 여기는 꼭!", null),
                new Input(7, "관광지", "필수카페", "필수카페"),
                new Input(8, "관광지", "별로 안 가고 싶어", null));
        assertThat(interpret(cards)).containsExactlyInAnyOrder(
                new Condition("MUST_VISIT", 3, Map.of(), "필수"),
                new Condition("NICE_TO_HAVE", 4, Map.of(), "시간이 남으면"),
                new Condition("AVOID", 5, Map.of(), "가지 말자"),
                new Condition("MUST_VISIT", 6, Map.of(), "꼭"),
                new Condition("AVOID", 8, Map.of(), "별로"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1일차 오전 또는 2일차 오후에", "첫날에 오전 또는 둘째 날에 오후", "첫날은 점심 혹은 둘째 날에는 저녁 식사",
            "첫날에 오전 10:00~11:00 또는 둘째 날에 오후 14:00~15:00"})
    void keepsEachDateWithItsOwnTimeInAnAlternative(String alternatives) {
        var card = new Input(1, "관광지", alternatives + " 30분", null);
        assertThat(interpret(List.of(card))).containsExactlyInAnyOrder(
                new Condition("UNSUPPORTED", 1, Map.of(), alternatives),
                new Condition("DURATION", 1, Map.of("minutes", 30), "30분"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"첫날 오전 말고 둘째 날 오후", "첫날 오전 10:00~11:00 말고 둘째 날 오후"})
    void stubAppliesNegationWhileValidatorKeepsTheProposedDay(String text) {
        var cards = List.of(new Input(1, "관광지", text, null));
        var day = new Condition("DAY_PIN", 1, Map.of("day", 2), "둘째 날");
        var period = new Condition("TIME_WINDOW", 1, Map.of("start", "12:00", "end", "17:00"), "오후");
        assertThat(interpret(cards)).containsExactlyInAnyOrder(day, period);

        var rows = List.of(new Condition("DAY_PIN", 1, Map.of("day", 1), "첫날"), day);
        assertThat(validate(cards, rows)).containsExactlyElementsOf(rows);
    }

    @Test
    void onlyStubDistinguishesTimeSpentVisitingFromWaitingAndTravelling() {
        var candidates = List.of(
                new Input(1, "관광지", "대기 2시간, 관람 30분", null),
                new Input(2, "관광지", "오후 2시 30분부터 4시 10분까지", null),
                new Input(3, "관광지", "이동시간 50분, 체류 1시간", null),
                new Input(4, "관광지", "이동에 30분, 관람 60분", null),
                new Input(5, "관광지", "공항에서 차로 약 30분, 관람 1시간", null),
                new Input(6, "관광지", "대기 약 30분, 체험 1시간", null),
                new Input(7, "관광지", "대기가 약 30분, 관람 1시간", null));
        assertThat(interpret(candidates)).filteredOn(c -> c.type().equals("DURATION")).containsExactly(
                new Condition("DURATION", 1, Map.of("minutes", 30), "30분"),
                new Condition("DURATION", 3, Map.of("minutes", 60), "1시간"),
                new Condition("DURATION", 4, Map.of("minutes", 60), "60분"),
                new Condition("DURATION", 5, Map.of("minutes", 60), "1시간"),
                new Condition("DURATION", 6, Map.of("minutes", 60), "1시간"),
                new Condition("DURATION", 7, Map.of("minutes", 60), "1시간"));
        var proposed = new Condition("DURATION", 5, Map.of("minutes", 30), "30분");
        assertThat(validate(candidates, List.of(proposed))).containsExactly(proposed);
    }

    @ParameterizedTest
    @CsvSource({"1.5시간, 90, 5시간, 300", "1시간 반, 90, 1시간, 60", "0.75시간, 45, 75시간, 4500"})
    void requiresTheEntireNumberAndUnitForFractionalHours(String span, int minutes, String part, int wrong) {
        var cards = List.of(new Input(1, "체험", span + " 체류", null));
        var stay = new Condition("DURATION", 1, Map.of("minutes", minutes), span);
        assertThat(interpret(cards)).containsExactly(stay);
        assertThat(validate(cards, List.of(
                new Condition("DURATION", 1, Map.of("minutes", minutes), part),
                new Condition("DURATION", 1, Map.of("minutes", wrong), span), stay))).containsExactly(stay);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.01시간", "24시간 반", "12345678901234567890.5시간", "1.5분"})
    void doesNotExtractPartialMinutesFromInvalidOrOutOfRangeDurations(String text) {
        assertThat(interpret(List.of(new Input(1, "체험", text, null)))).isEmpty();
    }

    @Test
    void distinguishesHalfAnHourFromTheStartOfTheNextWord() {
        var cards = List.of(new Input(1, "체험", "1시간 반이면 충분", null),
                new Input(2, "체험", "1시간 반드시 확보", null),
                new Input(3, "체험", "1시간 반짜리 체험(90분)", null),
                new Input(4, "체험", "체류는 1시간 반으로", null));
        assertThat(interpret(cards)).filteredOn(c -> c.type().equals("DURATION")).containsExactly(
                new Condition("DURATION", 1, Map.of("minutes", 90), "1시간 반"),
                new Condition("DURATION", 2, Map.of("minutes", 60), "1시간"),
                new Condition("DURATION", 3, Map.of("minutes", 90), "1시간 반"),
                new Condition("DURATION", 4, Map.of("minutes", 90), "1시간 반"));
    }

    @Test
    void keepsExplicitTimeAndDurationValues() {
        var cards = List.of(new Input(1, "관광지", "2일차 오전 10:00~11:00, 30분", null),
                new Input(2, "관광지", "2시간은 있어야 해", null));
        assertThat(interpret(cards)).containsExactlyInAnyOrder(
                new Condition("DAY_PIN", 1, Map.of("day", 2), "2일차"),
                new Condition("TIME_WINDOW", 1, Map.of("start", "10:00", "end", "11:00"), "10:00~11:00"),
                new Condition("DURATION", 1, Map.of("minutes", 30), "30분"),
                new Condition("DURATION", 2, Map.of("minutes", 120), "2시간"));
    }

    private List<Condition> interpret(List<Input> cards) {
        var answer = new StubConstraintModel(json).call("", json.writeValueAsString(cards));
        return new ConstraintValidator(json).validate(answer.json(), cards, 3);
    }

    private List<Condition> validate(List<Input> cards, List<Condition> rows) {
        var raw = json.writeValueAsString(Map.of("constraints", rows));
        return new ConstraintValidator(json).validate(raw, cards, 3);
    }
}
