package com.travelcanvas.backend.model.service.constraint;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
public class ConstraintValidator {
    private static final Pattern TIME = Pattern.compile("(?:[01]\\d|2[0-3]):[0-5]\\d");
    private static final Pattern NEXT = Pattern.compile(
            "(갔다가|들렀다가|보고|다음에?|이어서|(?:들른|방문한?|다녀온|본)\\s*후에?|→|->|then)\\s*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BEFORE = Pattern.compile(
            "^\\s*(?:보다\\s*먼저|(?:에?\\s*가기|방문)?\\s*전에?)(?=\\s|[,.!?]|$)");
    private final JsonMapper json;

    /** 잘못된 문서 구조는 호출자에게 재시도를 요청하고, 근거·범위·참조가 잘못된 조건은 개별 폐기한다. */
    public List<Condition> validate(String raw, List<Input> inputs, int tripDays) {
        var cards = new HashMap<Long, Input>();
        inputs.forEach(card -> cards.put(card.cardId(), card));
        var accepted = new LinkedHashSet<Condition>();
        for (var row : rows(raw)) {
            var condition = parse(row);
            var card = cards.get(condition.cardId());
            String span = condition.sourceSpan();
            if (card == null || card.nameDesc() == null || span.isBlank()
                    || span.codePointCount(0, span.length()) > 100 || !card.nameDesc().contains(span)) {
                continue;
            }

            String type = condition.type();
            var params = condition.params();
            // 외부에는 여행 기간을 보내지 않고 마지막 날을 서버에서 확정한다.
            if ("DAY_PIN".equals(type) && number(params.get("day")) == -1) {
                params = Map.of("day", tripDays);
            }
            if (!validValues(type, params, tripDays)) {
                continue;
            }
            if ("ORDER".equals(type) && !hasTarget(card, span, number(params.get("afterCardId")), cards)) {
                continue;
            }
            accepted.add(new Condition(type, card.cardId(), Map.copyOf(params), span));
        }
        return List.copyOf(accepted);
    }

    /** 사용자 수정에도 모델과 같은 형식·범위 검사를 적용한다. */
    public void validateParams(String type, Map<String, Object> params, int tripDays) {
        if (type == null || params == null || !validShape(type, params) || !validValues(type, params, tripDays)) {
            throw new IllegalArgumentException("INVALID_PARAMS");
        }
    }

    private JsonNode rows(String raw) {
        if (raw != null && !raw.isBlank()) {
            try {
                var root = json.reader(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(raw);
                if (root.size() == 1 && root.path("constraints").isArray()) {
                    return root.get("constraints");
                }
            } catch (JacksonException ignored) {
                // 구문 오류의 위치나 메시지에는 원문이 포함될 수 있다.
            }
        }
        throw new IllegalArgumentException("INVALID_SCHEMA");
    }

    private Condition parse(JsonNode row) {
        var id = row.path("cardId");
        if (row.size() != 4 || !id.isIntegralNumber() || !id.canConvertToLong() || !row.path("type").isString()
                || !row.path("sourceSpan").isString() || !row.path("params").isObject()) {
            throw new IllegalArgumentException("INVALID_SCHEMA");
        }
        var condition = json.treeToValue(row, Condition.class);
        if (!validShape(condition.type(), condition.params())) {
            throw new IllegalArgumentException("INVALID_SCHEMA");
        }
        return condition;
    }

    private boolean validShape(String type, Map<String, Object> params) {
        return switch (type) {
            case "MUST_VISIT", "NICE_TO_HAVE", "AVOID", "UNSUPPORTED" -> params.isEmpty();
            case "TIME_WINDOW" -> params.size() == 2 && params.get("start") instanceof String
                    && params.get("end") instanceof String;
            case "DAY_PIN" -> params.size() == 1 && integer(params.get("day"));
            case "DURATION" -> params.size() == 1 && integer(params.get("minutes"));
            case "ORDER" -> params.size() == 1 && integer(params.get("afterCardId"));
            case "WEATHER" -> params.size() == 1 && params.get("weather") instanceof String weather
                    && Set.of("RAIN", "CLEAR").contains(weather);
            case "MEAL_SLOT" -> params.size() == 1 && params.get("slot") instanceof String slot
                    && Set.of("BREAKFAST", "LUNCH", "DINNER").contains(slot);
            default -> false;
        };
    }

    private boolean validValues(String type, Map<String, Object> params, int tripDays) {
        return switch (type) {
            case "TIME_WINDOW" -> {
                String start = (String) params.get("start");
                String end = (String) params.get("end");
                yield TIME.matcher(start).matches() && TIME.matcher(end).matches() && start.compareTo(end) < 0;
            }
            case "DAY_PIN" -> number(params.get("day")) >= 1 && number(params.get("day")) <= tripDays;
            case "DURATION" -> number(params.get("minutes")) >= 1 && number(params.get("minutes")) <= 1440;
            case "ORDER" -> number(params.get("afterCardId")) > 0;
            default -> true;
        };
    }

    /** 순서 조건만 다른 후보를 참조한다. 방문 순서를 드러내는 표현과 대상 장소를 함께 확인한다. */
    private boolean hasTarget(Input source, String span, long targetId, Map<Long, Input> cards) {
        var target = cards.get(targetId);
        if (target == null || targetId == source.cardId() || target.placeName() == null || target.placeName().isBlank()
                || !span.contains(target.placeName())) {
            return false;
        }
        int at = span.indexOf(target.placeName());
        if (!NEXT.matcher(span.substring(0, at)).find()
                && !BEFORE.matcher(span.substring(at + target.placeName().length())).find()) {
            return false;
        }
        return cards.values().stream().noneMatch(other -> other.cardId() != targetId && other.placeName() != null
                && other.placeName().contains(target.placeName()) && span.contains(other.placeName()));
    }

    private static boolean integer(Object value) {
        return value instanceof Integer || value instanceof Long;
    }

    private static long number(Object value) {
        return ((Number) value).longValue();
    }
}
