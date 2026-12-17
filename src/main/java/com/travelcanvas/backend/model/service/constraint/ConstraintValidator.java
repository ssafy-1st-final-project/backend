package com.travelcanvas.backend.model.service.constraint;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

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
    private final JsonMapper json;

    /** 잘못된 문서 구조는 호출자에게 재시도를 요청하고, 근거·범위·참조가 잘못된 조건은 개별 폐기한다. */
    public List<Condition> validate(String raw, List<Input> inputs, int tripDays) {
        var cards = new HashMap<Long, Input>();
        inputs.forEach(card -> cards.put(card.cardId(), card));
        var accepted = new LinkedHashSet<Condition>();
        for (var row : rows(raw)) {
            var rawCondition = parse(row);
            var type = requireType(rawCondition.type(), "INVALID_SCHEMA");
            if (!type.hasShape(rawCondition.params())) {
                throw new IllegalArgumentException("INVALID_SCHEMA");
            }
            var condition = resolve(type, rawCondition, cards, false);
            if (condition == null) {
                continue;
            }
            if ("UNSUPPORTED".equals(condition.type())) {
                accepted.add(condition);
                continue;
            }
            var params = condition.params();
            // 외부에는 여행 기간을 보내지 않고 마지막 날을 서버에서 확정한다.
            if (type == ConstraintType.DAY_PIN && ConstraintType.number(params, "day") == -1) {
                params = Map.of("day", tripDays);
            }
            if (!type.inRange(params, tripDays)) {
                continue;
            }
            var proposal = new Condition(type.name(), condition.cardId(), Map.copyOf(params), condition.sourceSpan());
            // 시간대와 체류시간은 표현이 달라도 같은 값이면 한 번의 수정으로 제어한다.
            if ((type == ConstraintType.TIME_WINDOW || type == ConstraintType.DURATION)
                    && accepted.stream().anyMatch(existing -> existing.sameSubject(proposal)
                    && existing.params().equals(proposal.params()))) {
                continue;
            }
            accepted.add(proposal);
        }
        return List.copyOf(accepted);
    }

    /** 사용자 수정에도 모델과 같은 형식·범위 검사를 적용한다. */
    public void validateParams(String type, Map<String, Object> params, int tripDays) {
        var rule = requireType(type, "INVALID_PARAMS");
        if (params == null || !rule.hasShape(params) || !rule.inRange(params, tripDays)) {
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
        return json.treeToValue(row, Condition.class);
    }

    private ConstraintType requireType(String name, String error) {
        if (name != null) {
            try {
                return ConstraintType.valueOf(name);
            } catch (IllegalArgumentException ignored) {
                // 메시지에 모델이 반환한 문자열을 포함하지 않는다.
            }
        }
        throw new IllegalArgumentException(error);
    }

    /** 모델 응답과 사용자 수정에 남은 근거가 현재 후보의 원문과 일치하는지 확인한다. */
    Condition resolve(ConstraintType type, Condition condition, Map<Long, Input> cards, boolean userEdit) {
        var card = cards.get(condition.cardId());
        String span = condition.sourceSpan();
        if (card == null || card.nameDesc() == null || span == null || span.isBlank()
                || span.codePointCount(0, span.length()) > 100 || !card.nameDesc().contains(span)) {
            return null;
        }
        return type.resolve(condition, cards, userEdit);
    }
}
