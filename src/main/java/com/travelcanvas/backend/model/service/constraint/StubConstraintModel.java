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
    private static final List<Rule> RULES = List.of(
            new Rule("WEATHER", "비가?\\s*오면", Map.of("weather", "RAIN")),
            new Rule("WEATHER", "맑으면", Map.of("weather", "CLEAR")),
            new Rule("MEAL_SLOT", "아침(?:은|식사)", Map.of("slot", "BREAKFAST")),
            new Rule("MEAL_SLOT", "점심(?:은|에|식사)?", Map.of("slot", "LUNCH")),
            new Rule("MEAL_SLOT", "저녁(?:은|식사)", Map.of("slot", "DINNER")),
            new Rule("UNSUPPORTED", "분위기\\s*좋(?:은\\s*데로?|을\\s*때)|알아서\\s*추천", Map.of()));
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
            RULES.forEach(rule -> rule.match(text, id, result));
            NumericEvidence.addDayAndDuration(card, result);
            result.addAll(TimeWindows.find(card, text));
            for (var target : cards) {
                String span = ConstraintEvidence.orderSpan(card, target, cards, text);
                if (span != null) {
                    result.add(new Condition("ORDER", id, Map.of("afterCardId", target.cardId()), span));
                }
            }
        }
        return new Answer(json.writeValueAsString(Map.of("constraints", result)), 0, 0);
    }

    private record Rule(String type, Pattern pattern, Map<String, Object> params) {
        Rule(String type, String regex, Map<String, Object> params) {
            this(type, Pattern.compile(regex), params);
        }

        void match(String text, long cardId, List<Condition> result) {
            var match = pattern.matcher(text);
            if (match.find()) {
                result.add(new Condition(type, cardId, params, match.group()));
            }
        }
    }
}
