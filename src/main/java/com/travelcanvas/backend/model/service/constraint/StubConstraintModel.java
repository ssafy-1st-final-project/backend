package com.travelcanvas.backend.model.service.constraint;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.travelcanvas.backend.model.service.constraint.ConstraintEvidence.Preference;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.json.JsonMapper;

/** 개발용 예문을 해석한다. 실제 모델과 같은 응답 경로에서 원문과 범위를 다시 검사한다. */
@RequiredArgsConstructor
final class StubConstraintModel implements ConstraintModel {
    private static final Pattern UNSUPPORTED = Pattern.compile("분위기\\s*좋(?:은\\s*데로?|을\\s*때)|알아서\\s*추천");
    private final JsonMapper json;

    @Override
    public String name() {
        return "stub";
    }

    @Override
    public Answer call(String system, String input) {
        var result = new ArrayList<Condition>();
        var cards = List.of(json.readValue(input, Input[].class));
        for (var card : cards) {
            String text = card.nameDesc();
            if (text == null || text.isBlank()) {
                continue;
            }
            long id = card.cardId();
            for (var preference : Preference.values()) {
                String span = preference.find(card, text, cards);
                if (span != null) {
                    result.add(new Condition(preference.name(), id, Map.of(), span));
                }
            }
            for (var cue : ConstraintEvidence.WEATHER) {
                String span = cue.find(card, text, cards);
                if (span != null) {
                    result.add(new Condition("WEATHER", id, Map.of("weather", cue.weather()), span));
                }
            }
            var unsupported = UNSUPPORTED.matcher(text);
            if (unsupported.find()) {
                result.add(new Condition("UNSUPPORTED", id, Map.of(), unsupported.group()));
            }
            TimeExpression.find(card).forEach(expression -> result.add(expression.value()));
            for (var target : cards) {
                String span = ConstraintEvidence.orderSpan(card, target, cards, text);
                if (span != null) {
                    result.add(new Condition("ORDER", id, Map.of("afterCardId", target.cardId()), span));
                }
            }
        }
        return new Answer(json.writeValueAsString(Map.of("constraints", result)), 0, 0);
    }
}
