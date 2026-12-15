package com.travelcanvas.backend.model.service.arrange;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse.Assignment;
import com.travelcanvas.backend.model.service.arrange.ArrangementModel.Input;
import com.travelcanvas.backend.model.service.arrange.JejuRules.Labels;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import static com.travelcanvas.backend.model.service.arrange.JejuRules.REGION;
import static com.travelcanvas.backend.model.service.arrange.JejuRules.THEME;
import static com.travelcanvas.backend.model.service.arrange.JejuRules.UNKNOWN;

@Service
@RequiredArgsConstructor
public class ArrangementClassifier {
    private static final Set<String> AMBIGUOUS = Set.of("제주", "제주도", "제주시", "서귀포", "서귀포시");
    private final JejuRules rules;
    private final ArrangementModel model;
    private final ArrangementPrompt prompt;
    private final ArrangementBudget budget;
    private final JsonMapper json;

    public record Result(Map<Long, Labels> labels, String mode, String model, String hash) {
    }

    private record Slot(long cardId, String axis) {
    }

    /** G0 결과를 고정하고 분류할 근거가 남아 있는 축만 모델에 전달한다. */
    public Result classify(long boardId, List<Card> cards) {
        var baseline = new LinkedHashMap<Long, Labels>();
        var inputs = new LinkedHashMap<Long, Input>();
        for (var card : cards) {
            var labels = rules.classify(card);
            baseline.put(card.cardId(), labels);
            if (card.nameDesc() == null || card.nameDesc().isBlank()) {
                continue;
            }
            var axes = new ArrayList<String>();
            if (card.placeId() == null && !AMBIGUOUS.contains(card.nameDesc().strip())) {
                axes.add(REGION);
            }
            if (UNKNOWN.equals(labels.theme().key())) {
                axes.add(THEME);
            }
            if (!axes.isEmpty()) {
                inputs.put(card.cardId(), new Input(card.cardId(), card.category(), card.nameDesc(), axes));
            }
        }
        var fallback = new Result(baseline, "RULE_ONLY", null, null);
        if (inputs.isEmpty()) {
            return fallback;
        }
        String payload = json.writeValueAsString(inputs.values());
        var call = budget.reserve(boardId, model.name(), prompt, payload);
        if (call == null) {
            return fallback;
        }

        long start = System.nanoTime();
        ArrangementModel.Answer answer = null;
        String status = "FAILED";
        try {
            answer = model.call(prompt.system, payload);
            status = "INVALID_OUTPUT";
            var accepted = validate(answer.json(), inputs);
            var merged = new LinkedHashMap<Long, Labels>();
            baseline.forEach((id, labels) -> merged.put(id, new Labels(
                    accepted.getOrDefault(new Slot(id, REGION), labels.region()),
                    accepted.getOrDefault(new Slot(id, THEME), labels.theme()))));
            status = "SUCCESS";
            return new Result(merged, "AI", model.name(), prompt.hash);
        } catch (RuntimeException ex) {
            // 공급자 예외와 파싱 오류에는 카드 원문이 포함될 수 있으므로 상태 코드만 기록한다.
            return fallback;
        } finally {
            budget.complete(call, answer, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), status);
        }
    }

    /** 보드 외 ID, 요청하지 않은 축, 중복 배정, 허용 목록 밖의 값과 원문에 없는 근거를 버린다. */
    private Map<Slot, Assignment> validate(String raw, Map<Long, Input> inputs) {
        var document = json.readTree(raw);
        var rows = document.path("assignments");
        if (!rows.isArray() || document.size() != 1) {
            throw new IllegalArgumentException("INVALID_SCHEMA");
        }
        var accepted = new HashMap<Slot, Assignment>();
        var seen = new HashSet<Slot>();
        for (var row : rows) {
            var id = row.path("cardId");
            if (!id.isIntegralNumber() || !id.canConvertToLong() || row.size() != 4
                    || !row.path("axis").isString() || !row.path("key").isString()
                    || !row.path("sourceSpan").isString()) {
                throw new IllegalArgumentException("INVALID_SCHEMA");
            }
            var input = inputs.get(id.asLong());
            String axis = row.get("axis").asString();
            if (input == null || !input.axes().contains(axis)) {
                continue;
            }
            var slot = new Slot(input.cardId(), axis);
            if (!seen.add(slot)) {
                accepted.remove(slot);
                continue;
            }
            String key = row.get("key").asString();
            String span = row.get("sourceSpan").asString();
            if (REGION.equals(axis) && AMBIGUOUS.contains(span.strip())) {
                continue;
            }
            if (rules.options(axis).containsKey(key) && !span.isBlank()
                    && span.codePointCount(0, span.length()) <= 100 && input.nameDesc().contains(span)) {
                accepted.put(slot, Assignment.builder().key(key).origin("LLM").sourceSpan(span).build());
            }
        }
        return accepted;
    }
}
