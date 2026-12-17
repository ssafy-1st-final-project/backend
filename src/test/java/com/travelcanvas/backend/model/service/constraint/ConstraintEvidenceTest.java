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

class ConstraintEvidenceTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final ConstraintValidator validator = new ConstraintValidator(json);
    private final StubConstraintModel stub = new StubConstraintModel(json);

    @ParameterizedTest
    @CsvSource({
            "우도 갔다가 성산일출봉, 갔다가 성산일출봉",
            "우도에 들렀다가 성산일출봉, 들렀다가 성산일출봉",
            "우도는 성산일출봉보다 먼저, 성산일출봉보다 먼저",
            "여기 갔다가 성산일출봉 말고 우도로, 갔다가 성산일출봉",
            "여기 갔다가 성산일출봉은 빼고 우도로, 갔다가 성산일출봉"
    })
    void rejectsAnotherSourceOrAnExcludedDestinationEvenWithAShortQuote(String text, String quote) {
        var inputs = cards(text);
        assertThat(stubRows(inputs)).extracting(Condition::type).doesNotContain("ORDER");
        assertThat(validate(inputs, order(text), order(quote))).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "여기 갔다가 성산일출봉, 갔다가 성산일출봉",
            "섭지코지는 성산일출봉보다 먼저, 성산일출봉보다 먼저",
            "마지막 날에 무조건 1시간 30분 갔다가 성산일출봉, 갔다가 성산일출봉",
            "우도 갔다가 성산일출봉. 여기 들렀다가 성산일출봉, 들렀다가 성산일출봉"
    })
    void keepsOnlyTheOrderGroundedInTheCurrentClause(String text, String quote) {
        var inputs = cards(text);
        var expected = order(quote);
        assertThat(stubRows(inputs)).filteredOn(row -> row.type().equals("ORDER")).containsExactly(expected);
        assertThat(validate(inputs, expected)).containsExactly(expected);
    }

    @Test
    void doesNotTransferTheDestinationExclusionToTheCurrentCard() {
        var inputs = cards("여기 갔다가 성산일출봉에 가지 말자");
        var avoid = new Condition("AVOID", 1, Map.of(), "가지 말자");
        assertThat(stubRows(inputs)).isEmpty();
        assertThat(validate(inputs, order("갔다가 성산일출봉"), avoid)).isEmpty();
    }

    @Test
    void keepsThePreferenceBeforeTheDestination() {
        var inputs = cards("여기 꼭 갔다가 성산일출봉");
        var preference = mustVisit("꼭");
        var order = order("갔다가 성산일출봉");
        assertThat(stubRows(inputs)).containsExactlyInAnyOrder(preference, order);
        assertThat(validate(inputs, preference, order)).containsExactly(preference, order);
    }

    @Test
    void doesNotMistakePartOfTheSourceNameForAnotherPlace() {
        var inputs = List.of(new Input(1, "관광지", "우도 등대공원 갔다가 성산일출봉", "우도 등대공원"),
                new Input(2, "관광지", null, "성산일출봉"), new Input(3, "관광지", null, "우도"));
        var expected = order("갔다가 성산일출봉");
        assertThat(stubRows(inputs)).containsExactly(expected);
        assertThat(validate(inputs, expected)).containsExactly(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "예약 필수, 필수",
            "사전 예약은 필수, 필수",
            "여긴 꼭 예약해야 해, 꼭",
            "예약은 미리 꼭 해야 해, 꼭",
            "주차권 필수, 필수",
            "우도는 꼭 가자, 꼭",
            "꼭 우도에 가자, 꼭",
            "여기 꼭 갈 필요는 없어, 꼭",
            "꼭 갈치조림 주문, 꼭",
            "꼭 방문객 등록, 꼭",
            "꼭 방문하지 않아도 돼, 꼭",
            "꼭 방문 안 해도 돼, 꼭",
            "꼭 가야 할 필요는 없어, 꼭",
            "꼭 섭지코지에 안 가자, 꼭",
            "꼭 섭지코지에 안 방문해도 돼, 꼭",
            "꼭 안 들러도 돼, 꼭",
            "꼭 안다녀와도 돼, 꼭",
            "꼭 섭지코지에 못 들러도 괜찮아, 꼭",
            "꼭 방문해야 하는 건 아니야, 꼭",
            "반드시 섭지코지를 방문할 필요는 없어, 반드시",
            "무조건 갈 필요가 없어, 무조건"
    })
    void requiresAnAffirmativeVisitPreferenceForTheCurrentCard(String text, String quote) {
        var inputs = cards(text);
        assertThat(stubRows(inputs)).extracting(Condition::type).doesNotContain("MUST_VISIT");
        assertThat(validate(inputs, mustVisit(text), mustVisit(quote))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"여긴 무조건", "섭지코지는 필수", "방문 필수", "꼭 섭지코지에 가자", "꼭 들르자",
            "꼭 방문해야 해", "꼭 갈 거야", "꼭 갈게요", "꼭 갈래요"})
    void keepsExplicitVisitsAndShortPreferences(String text) {
        var inputs = cards(text);
        assertThat(stubRows(inputs)).extracting(Condition::type).containsExactly("MUST_VISIT");
        assertThat(validate(inputs, mustVisit(text))).containsExactly(mustVisit(text));
    }

    @ParameterizedTest
    @CsvSource({"비 오면, RAIN, CLEAR", "비가 오면, RAIN, CLEAR", "비 오는 날, RAIN, CLEAR",
            "맑으면, CLEAR, RAIN", "맑은 날, CLEAR, RAIN"})
    void requiresWeatherToMatchTheQuotedCondition(String cue, String weather, String opposite) {
        var inputs = cards(cue + " 시장 구경");
        var expected = new Condition("WEATHER", 1, Map.of("weather", weather), cue);
        var reversed = new Condition("WEATHER", 1, Map.of("weather", opposite), cue);
        var unrelated = new Condition("WEATHER", 1, Map.of("weather", weather), "시장 구경");
        assertThat(stubRows(inputs)).containsExactly(expected);
        assertThat(validate(inputs, expected, reversed, unrelated)).containsExactly(expected);
    }

    @Test
    void checksWeatherAtTheQuotedLocationEvenWithALongerQuote() {
        var inputs = cards("비 오면 우도. 맑으면 여기");
        var rain = new Condition("WEATHER", 1, Map.of("weather", "RAIN"), "비 오면");
        var clear = new Condition("WEATHER", 1, Map.of("weather", "CLEAR"), "맑으면 여기");
        assertThat(stubRows(inputs)).containsExactly(new Condition("WEATHER", 1, Map.of("weather", "CLEAR"), "맑으면"));
        assertThat(validate(inputs, rain, clear)).containsExactly(clear);
    }

    @Test
    void checksBothSidesOfTheQuoteInItsOwnClause() {
        var inputs = cards("우도는 첫날 오전. 여긴 둘째 날 오후. 저녁에 성산일출봉");
        var morning = new Condition("TIME_WINDOW", 1, Map.of("start", "09:00", "end", "12:00"), "오전");
        var afternoon = new Condition("TIME_WINDOW", 1, Map.of("start", "12:00", "end", "17:00"), "둘째 날 오후");
        var evening = new Condition("TIME_WINDOW", 1, Map.of("start", "17:00", "end", "21:00"), "저녁에");
        assertThat(validate(inputs, morning, afternoon, evening)).containsExactly(afternoon);
    }

    @Test
    void onlyKeepsTheOccurrenceThatBelongsToTheCurrentCard() {
        var inputs = cards("시간 되면 우도에 가자. 여긴 시간 되면");
        var other = new Condition("NICE_TO_HAVE", 1, Map.of(), "시간 되면 우도에 가자");
        var current = new Condition("NICE_TO_HAVE", 1, Map.of(), "여긴 시간 되면");
        assertThat(validate(inputs, other, current)).containsExactly(current);
    }

    @Test
    void keepsVisitPreferenceSeparateFromBookingRequirement() {
        var inputs = cards("예약 필수. 여긴 필수 코스");
        assertThat(stubRows(inputs)).containsExactly(mustVisit("필수"));
        assertThat(validate(inputs, mustVisit("예약 필수"), mustVisit("여긴 필수 코스")))
                .containsExactly(mustVisit("여긴 필수 코스"));
    }

    private List<Input> cards(String text) {
        return List.of(new Input(1, "관광지", text, "섭지코지"),
                new Input(2, "관광지", null, "성산일출봉"), new Input(3, "관광지", null, "우도"));
    }

    private Condition order(String span) {
        return new Condition("ORDER", 1, Map.of("afterCardId", 2), span);
    }

    private Condition mustVisit(String span) {
        return new Condition("MUST_VISIT", 1, Map.of(), span);
    }

    private List<Condition> stubRows(List<Input> inputs) {
        var response = stub.call("", json.writeValueAsString(inputs));
        return List.of(json.treeToValue(json.readTree(response.json()).get("constraints"), Condition[].class));
    }

    private List<Condition> validate(List<Input> inputs, Condition... rows) {
        return validator.validate(json.writeValueAsString(Map.of("constraints", rows)), inputs, 3);
    }
}
