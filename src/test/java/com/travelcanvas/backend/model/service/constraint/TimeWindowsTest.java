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

class TimeWindowsTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final ConstraintValidator validator = new ConstraintValidator(json);

    @ParameterizedTest
    @CsvSource({
            "아침식사로, 07:00, 10:00",
            "점심으로, 11:00, 14:00",
            "오전 일찍, 09:00, 12:00",
            "오후에, 12:00, 17:00",
            "저녁에, 17:00, 21:00",
            "밤에, 19:00, 23:59",
            "밤, 19:00, 23:59",
            "18:30~20:00, 18:30, 20:00",
            "오후 2시부터 4시까지, 14:00, 16:00",
            "오후 2시 30분부터 4시 15분까지, 14:30, 16:15",
            "오후 2시~4시 반, 14:00, 16:30",
            "오전 11시~오후 1시, 11:00, 13:00",
            "오후 12시~2시, 12:00, 14:00",
            "14시부터 16시까지, 14:00, 16:00"
    })
    void acceptsOnlyWindowsMatchingTheQuotedTime(String span, String start, String end) {
        var cards = List.of(new Input(1, "관광지", span + " 방문", null));
        var expected = window(span, start, end);
        var rows = List.of(window(span, "09:00", "11:00"), window("방문", start, end), expected);
        String raw = json.writeValueAsString(Map.of("constraints", rows));
        assertThat(validator.validate(raw, cards, 2)).containsExactly(expected);
    }

    @Test
    void rendersTheTimeTableInTheSystemMessage() throws Exception {
        var prompt = new ConstraintPrompt();
        assertThat(prompt.system).contains("아침 07:00~10:00", "점심 11:00~14:00", "저녁 17:00~21:00",
                "밤 19:00~23:59").doesNotContain("{{", "MEAL_SLOT");
        assertThat(prompt.schema).contains("TIME_WINDOW").doesNotContain("MEAL_SLOT", "\"slot\"");
    }

    @Test
    void explicitIntervalTakesPrecedenceOverANamedPeriodInTheSameQuote() {
        var span = "저녁 18:30~20:00";
        var expected = window(span, "18:30", "20:00");
        var rows = List.of(expected, window(span, "17:00", "21:00"));
        var cards = List.of(new Input(1, "관광지", span, null));
        assertThat(validator.validate(json.writeValueAsString(Map.of("constraints", rows)), cards, 2))
                .containsExactly(expected);
    }

    @Test
    void aMealLabelCannotReplaceSpecificHoursOrCreateAWindowWithoutEvidence() {
        var text = "점심 11:30~12:30 국수";
        var cards = List.of(new Input(1, "음식·카페", text, null));
        var exact = window("11:30~12:30", "11:30", "12:30");
        var rows = List.of(exact, window("점심", "11:00", "14:00"), window("국수", "11:00", "14:00"));
        assertThat(validator.validate(json.writeValueAsString(Map.of("constraints", rows)), cards, 2))
                .containsExactly(exact);
        assertThat(validator.validate("{\"constraints\":[]}", cards, 2)).isEmpty();
    }

    @Test
    void aPartialQuoteCannotBroadenOrTruncateTheOriginalInterval() {
        var span = "오후 2시부터 4시 20분까지";
        var cards = List.of(new Input(1, "관광지", span, null));
        var expected = window(span, "14:00", "16:20");
        var rows = List.of(window("오후", "12:00", "17:00"), window(span, "12:00", "17:00"),
                window("오후 2시부터 4시", "14:00", "16:00"), window("2시부터 4시 20분", "02:00", "04:20"), expected);
        assertThat(validator.validate(json.writeValueAsString(Map.of("constraints", rows)), cards, 2))
                .containsExactly(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2시~4시", "오후 2시", "오후 4시부터 2시까지", "오후 2시 65분~4시", "오후 25:00~26:00"})
    void doesNotReplaceAnIncompleteOrInvalidTimeWithABroadWindow(String text) {
        var cards = List.of(new Input(1, "관광지", text, null));
        var rows = List.of(window(text, "12:00", "17:00"));
        assertThat(validator.validate(json.writeValueAsString(Map.of("constraints", rows)), cards, 2)).isEmpty();
    }

    private Condition window(String span, String start, String end) {
        return new Condition("TIME_WINDOW", 1, Map.of("start", start, "end", end), span);
    }
}
