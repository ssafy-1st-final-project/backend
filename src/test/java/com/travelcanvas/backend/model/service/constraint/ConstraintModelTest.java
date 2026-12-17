package com.travelcanvas.backend.model.service.constraint;

import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import org.junit.jupiter.api.Test;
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

    @Test
    void keepsEachDateWithItsOwnTimeInAnAlternative() {
        String alternatives = "1일차 오전 또는 2일차 오후에";
        var card = new Input(1, "관광지", alternatives + " 30분", null);
        assertThat(interpret(List.of(card))).containsExactlyInAnyOrder(
                new Condition("UNSUPPORTED", 1, Map.of(), alternatives),
                new Condition("DURATION", 1, Map.of("minutes", 30), "30분"));
    }

    @Test
    void distinguishesTimeSpentVisitingFromWaitingTravellingAndClockMinutes() {
        var candidates = List.of(
                new Input(1, "관광지", "대기 2시간, 관람 30분", null),
                new Input(2, "관광지", "오후 2시 30분부터 4시 10분까지", null),
                new Input(3, "관광지", "이동시간 50분, 체류 1시간", null));
        assertThat(interpret(candidates)).filteredOn(c -> c.type().equals("DURATION")).containsExactly(
                new Condition("DURATION", 1, Map.of("minutes", 30), "30분"),
                new Condition("DURATION", 3, Map.of("minutes", 60), "1시간"));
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
}
