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

    @Test
    void keepsTheModelWindowWhenTheQuoteIsPresentAndTheTimesAreValid() {
        var cards = List.of(new Input(1, "관광지", "해 질 무렵에 가고 저녁에 다시 오자", null));
        var first = window("해 질 무렵", "18:30", "19:00");
        var second = window("저녁에", "09:00", "11:00");
        var invented = window("오전", "09:00", "12:00");
        var raw = json.writeValueAsString(Map.of("constraints", List.of(first, second, invented)));
        var result = validator.inspect(raw, cards, 2, null);
        assertThat(result.conditions()).containsExactly(first, second);
        assertThat(result.rejectedEvidence()).isOne();
    }

    @Test
    void rendersTheTimeTableInTheSystemMessage() throws Exception {
        var prompt = new ConstraintPrompt();
        assertThat(prompt.system).contains("아침 07:00~10:00", "점심 11:00~14:00", "오전 09:00~12:00",
                "오후 12:00~17:00", "저녁 17:00~21:00", "밤 19:00~23:59").doesNotContain("{{", "MEAL_SLOT");
        assertThat(prompt.schema).contains("TIME_WINDOW").doesNotContain("MEAL_SLOT", "\"slot\"");
    }

    @ParameterizedTest
    @CsvSource({"9:00, 10:00", "09:00, 24:00", "12:60, 13:00", "12:00, 12:00", "16:00, 12:00"})
    void rejectsMalformedOrReversedTimesWithoutCountingThemAsMissingQuotes(String start, String end) {
        var cards = List.of(new Input(1, "관광지", "점심에", null));
        var rows = List.of(window("점심에", start, end));
        var result = validator.inspect(json.writeValueAsString(Map.of("constraints", rows)), cards, 2, null);
        assertThat(result.conditions()).isEmpty();
        assertThat(result.rejectedEvidence()).isZero();
    }

    private Condition window(String span, String start, String end) {
        return new Condition("TIME_WINDOW", 1, Map.of("start", start, "end", end), span);
    }
}
