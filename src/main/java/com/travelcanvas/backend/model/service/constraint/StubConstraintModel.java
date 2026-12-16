package com.travelcanvas.backend.model.service.constraint;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.json.JsonMapper;

/** 개발용 예문을 해석한다. 실제 모델과 같은 응답 경로에서 원문과 범위를 다시 검사한다. */
@RequiredArgsConstructor
final class StubConstraintModel implements ConstraintModel {
    private static final List<Rule> RULES = List.of(
            new Rule("MUST_VISIT", "무조건|꼭(?!대기)", Map.of()),
            new Rule("NICE_TO_HAVE", "시간\\s*되면|가능하면", Map.of()),
            new Rule("AVOID", "별로|가지\\s*말자|빼자", Map.of()),
            new Rule("DAY_PIN", "첫\\s*날", Map.of("day", 1)),
            new Rule("DAY_PIN", "둘째\\s*날", Map.of("day", 2)),
            new Rule("DAY_PIN", "마지막\\s*날", Map.of("day", -1)),
            new Rule("WEATHER", "비가?\\s*오면", Map.of("weather", "RAIN")),
            new Rule("WEATHER", "맑으면", Map.of("weather", "CLEAR")),
            new Rule("MEAL_SLOT", "아침(?:은|식사)", Map.of("slot", "BREAKFAST")),
            new Rule("MEAL_SLOT", "점심(?:은|에|식사)?", Map.of("slot", "LUNCH")),
            new Rule("MEAL_SLOT", "저녁(?:은|식사)", Map.of("slot", "DINNER")),
            new Rule("UNSUPPORTED", "분위기\\s*좋(?:은\\s*데로?|을\\s*때)|알아서\\s*추천", Map.of()));
    private static final Pattern DAY = Pattern.compile("(?<!\\d)(\\d{1,3})일\\s*차");
    private static final Pattern DURATION = Pattern.compile(
            "(?<!\\d)(?:(\\d{1,2})시간(?:\\s*(\\d{1,2})분)?|(\\d{1,4})분)");
    private static final Pattern TIME = Pattern.compile("(\\d\\d:\\d\\d)\\s*[~–-]\\s*(\\d\\d:\\d\\d)");
    private static final List<Rule> WINDOWS = List.of(
            new Rule("TIME_WINDOW", "오전(?:에|\\s*일찍)?", Map.of("start", "09:00", "end", "12:00")),
            new Rule("TIME_WINDOW", "오후에?", Map.of("start", "12:00", "end", "17:00")),
            new Rule("TIME_WINDOW", "저녁(?!은|식사)에?", Map.of("start", "17:00", "end", "21:00")));
    private final JsonMapper json;

    @Override
    public String name() {
        return "stub";
    }

    @Override
    public Answer call(String system, String input) {
        var result = new ArrayList<Condition>();
        var cards = json.readValue(input, Input[].class);
        for (var card : cards) {
            String text = card.nameDesc();
            if (text == null || text.isBlank()) {
                continue;
            }
            long id = card.cardId();
            RULES.forEach(rule -> rule.match(text, id, result));
            var day = DAY.matcher(text);
            if (day.find()) {
                result.add(new Condition("DAY_PIN", id, Map.of("day", Integer.parseInt(day.group(1))), day.group()));
            }
            var window = TIME.matcher(text);
            if (window.find()) {
                var params = Map.<String, Object>of("start", window.group(1), "end", window.group(2));
                result.add(new Condition("TIME_WINDOW", id, params, window.group()));
            } else {
                WINDOWS.forEach(rule -> rule.match(text, id, result));
            }
            var duration = DURATION.matcher(text);
            if (duration.find()) {
                int minutes = duration.group(1) == null ? Integer.parseInt(duration.group(3))
                        : Integer.parseInt(duration.group(1)) * 60;
                minutes += duration.group(2) == null ? 0 : Integer.parseInt(duration.group(2));
                result.add(new Condition("DURATION", id, Map.of("minutes", minutes), duration.group()));
            }
            for (var target : cards) {
                if (target.cardId() == id || target.placeName() == null || target.placeName().isBlank()
                        || !text.contains(target.placeName())) {
                    continue;
                }
                var order = Pattern.compile("(?:갔다가|다음에?|들른 후)\\s*" + Pattern.quote(target.placeName()));
                var match = order.matcher(text);
                if (match.find()) {
                    result.add(new Condition("ORDER", id, Map.of("afterCardId", target.cardId()), match.group()));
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
