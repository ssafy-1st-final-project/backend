package com.travelcanvas.backend.model.service.constraint;

import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class TimeWindowsTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final ConstraintValidator validator = new ConstraintValidator(json);

    @ParameterizedTest
    @CsvSource({
            "오전 일찍, 09:00, 12:00",
            "오후에, 12:00, 17:00",
            "저녁에, 17:00, 21:00",
            "밤에, 19:00, 23:59",
            "밤, 19:00, 23:59",
            "18:30~20:00, 18:30, 20:00"
    })
    void stubAndValidatorAgreeWithTheTimeInTheQuote(String span, String start, String end) {
        var cards = List.of(new Input(1, "관광지", span + " 방문", null));
        var expected = window(span, start, end);
        var answer = new StubConstraintModel(json).call("", json.writeValueAsString(cards));
        assertThat(validator.validate(answer.json(), cards, 2)).containsExactly(expected);

        var rows = List.of(expected, window(span, "09:00", "11:00"), window("방문", start, end));
        String raw = json.writeValueAsString(Map.of("constraints", rows));
        assertThat(validator.validate(raw, cards, 2)).containsExactly(expected);
    }

    @Test
    void rendersTheTimeTableInTheSystemMessage() throws Exception {
        var prompt = new ConstraintPrompt();
        assertThat(prompt.system).contains("저녁 17:00~21:00", "밤 19:00~23:59").doesNotContain("{{");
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
    void excludesDinnerAndWordsContainingNight() {
        var cards = List.of(new Input(1, "음식·카페", "밤빵집에서 저녁은 여기", null));
        var answer = new StubConstraintModel(json).call("", json.writeValueAsString(cards));
        assertThat(validator.validate(answer.json(), cards, 2))
                .containsExactly(new Condition("MEAL_SLOT", 1, Map.of("slot", "DINNER"), "저녁은"));
    }

    private Condition window(String span, String start, String end) {
        return new Condition("TIME_WINDOW", 1, Map.of("start", start, "end", end), span);
    }
}
