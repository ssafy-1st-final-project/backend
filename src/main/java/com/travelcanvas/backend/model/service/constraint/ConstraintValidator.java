package com.travelcanvas.backend.model.service.constraint;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Step;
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
        return validate(raw, inputs, tripDays, null);
    }

    /** 재시도마다 모델의 제안과 실제 검증 결과를 카테고리 기본값 적용 전에 집계한다. */
    List<Condition> validate(String raw, List<Input> inputs, int tripDays, Step step) {
        return inspect(raw, inputs, tripDays, step).conditions();
    }

    public record Validation(List<Condition> conditions, int proposed, int rejectedEvidence) {
    }

    /** 평가에서는 참조·범위 오류와 근거 오류를 구분하고 규칙 기본값을 분모에서 제외한다. */
    public Validation inspect(String raw, List<Input> inputs, int tripDays, Step step) {
        // 응답 구조를 읽지 못하면 건수를 생략한다. 정상적인 빈 배열만 제안 0건이다.
        var proposals = rows(raw);
        var rejected = new Rejections();
        List<Condition> accepted = null;
        try {
            accepted = validateRows(proposals, inputs, tripDays, rejected);
            return new Validation(accepted, proposals.size(), rejected.evidence);
        } finally {
            if (step != null) {
                rejected.recordCounts(step, proposals, accepted);
            }
        }
    }

    private List<Condition> validateRows(JsonNode proposals, List<Input> inputs, int tripDays, Rejections rejected) {
        var cards = new HashMap<Long, Input>();
        inputs.forEach(card -> cards.put(card.cardId(), card));
        var accepted = new LinkedHashSet<Condition>();
        for (var row : proposals) {
            var condition = parse(row);
            var type = requireType(condition.type(), "INVALID_SCHEMA");
            if (!type.hasShape(condition.params())) {
                throw new IllegalArgumentException("INVALID_SCHEMA");
            }
            if (!hasEvidence(type, condition, cards)) {
                if (!cards.containsKey(condition.cardId()) || (type == ConstraintType.ORDER
                        && !cards.containsKey(ConstraintType.number(condition.params(), "afterCardId")))) {
                    rejected.missingCard++;
                } else {
                    rejected.evidence++;
                }
                continue;
            }
            var params = condition.params();
            // 외부에는 여행 기간을 보내지 않고 마지막 날을 서버에서 확정한다.
            if (type == ConstraintType.DAY_PIN && ConstraintType.number(params, "day") == -1) {
                params = Map.of("day", tripDays);
            }
            if (!type.inRange(params, tripDays)) {
                rejected.range++;
                continue;
            }
            var proposal = new Condition(type.name(), condition.cardId(), Map.copyOf(params), condition.sourceSpan());
            // 시간대와 체류시간은 표현이 달라도 같은 값이면 한 번의 수정으로 제어한다.
            boolean sameValue = (type == ConstraintType.TIME_WINDOW || type == ConstraintType.DURATION)
                    && accepted.stream().anyMatch(existing -> existing.sameSubject(proposal)
                    && existing.params().equals(proposal.params()));
            if (sameValue || !accepted.add(proposal)) {
                rejected.duplicate++;
            }
        }
        return List.copyOf(accepted);
    }

    private static final class Rejections {
        int missingCard;
        int evidence;
        int range;
        int duplicate;

        void recordCounts(Step step, JsonNode proposals, List<Condition> accepted) {
            // 스키마 오류는 앞서 통과한 행을 포함해 응답 전체가 폐기된다.
            boolean invalid = accepted == null;
            int total = proposals.size();
            step.count("proposed_count", total);
            step.count("accepted_count", invalid ? 0 : accepted.size());
            step.count("rejected_schema", invalid ? total : 0);
            step.count("rejected_missing_card", invalid ? 0 : missingCard);
            step.count("rejected_evidence", invalid ? 0 : evidence);
            step.count("rejected_range", invalid ? 0 : range);
            step.count("rejected_duplicate", invalid ? 0 : duplicate);
            // 응답의 임의 문자열은 속성 이름에도 쓰지 않는다.
            for (var type : ConstraintType.values()) {
                String key = type.name().toLowerCase(Locale.ROOT);
                step.count("proposed_" + key, proposals.valueStream().filter(row -> {
                    String raw = row.path("type").asString("");
                    return type.name().equals(raw) || type == ConstraintType.TIME_WINDOW && "MEAL_SLOT".equals(raw);
                }).count());
                step.count("accepted_" + key, invalid ? 0 : accepted.stream()
                        .filter(item -> type.name().equals(item.type())).count());
            }
        }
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
        // 이전 형식도 슬롯 값을 확인한 후 동일한 시간대와 원문 인용 검증을 거친다.
        var condition = json.treeToValue(row, Condition.class);
        try {
            return condition.normalized();
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("INVALID_SCHEMA");
        }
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

    /** 원문 인용과 순서 조건의 대상 참조만 대조한다. 날짜와 시간의 해석은 모델에 맡긴다. */
    boolean hasEvidence(ConstraintType type, Condition condition, Map<Long, Input> cards) {
        var card = cards.get(condition.cardId());
        String span = condition.sourceSpan();
        if (card == null || card.nameDesc() == null || span == null || span.isBlank()
                || span.codePointCount(0, span.length()) > 100 || !card.nameDesc().contains(span)) {
            return false;
        }
        if (type != ConstraintType.ORDER) {
            return true;
        }
        var target = cards.get(ConstraintType.number(condition.params(), "afterCardId"));
        return target != null && target.cardId() != condition.cardId() && target.placeName() != null
                && !target.placeName().isBlank() && span.contains(target.placeName());
    }
}
