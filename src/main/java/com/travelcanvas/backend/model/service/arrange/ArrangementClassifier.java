package com.travelcanvas.backend.model.service.arrange;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse.Assignment;
import com.travelcanvas.backend.model.service.arrange.ArrangementModel.Input;
import com.travelcanvas.backend.model.service.arrange.JejuRules.Labels;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import static com.travelcanvas.backend.model.service.arrange.JejuRules.REGION;
import static com.travelcanvas.backend.model.service.arrange.JejuRules.THEME;
import static com.travelcanvas.backend.model.service.arrange.JejuRules.UNKNOWN;

@Service
@RequiredArgsConstructor
public class ArrangementClassifier {
    private final JejuRules rules;
    private final Optional<ArrangementModel> model;
    private final ArrangementPrompt prompt;
    private final AiCallRunner calls;
    private final AiTracing tracing;
    private final JsonMapper json;

    public record Result(Map<Long, Labels> labels, String mode, String model, String hash) {
    }

    private record Slot(long cardId, String axis) {
    }

    /** G0 결과를 보존하고 장소가 없는 카드의 권역과 미분류 테마를 모델에 요청한다. */
    public Result classify(long boardId, List<Card> cards) {
        try (var trace = tracing.start("arrange")) {
            var baseline = new LinkedHashMap<Long, Labels>();
            var inputs = new LinkedHashMap<Long, Input>();
            try (var step = trace.step("rules")) {
                classifyByRules(cards, baseline, inputs);
            }
            if (model.isPresent() && !inputs.isEmpty()) {
                var activeModel = model.orElseThrow();
                var request = new AiCallRunner.Request(boardId, "ARRANGE", activeModel, ArrangementPrompt.FILE,
                        prompt.hash, prompt.system, prompt.schema, OpenAiArrangementModel.MAX_OUTPUT,
                        json.writeValueAsString(inputs.values()));
                var result = calls.run(trace, request, raw -> validate(raw, inputs));
                var accepted = result.value();
                if (accepted != null) {
                    baseline.replaceAll((id, labels) -> new Labels(
                            accepted.getOrDefault(new Slot(id, REGION), labels.region()),
                            accepted.getOrDefault(new Slot(id, THEME), labels.theme())));
                    return new Result(baseline, "AI", activeModel.name(), prompt.hash);
                }
            }
            return new Result(baseline, "RULE_ONLY", null, null);
        }
    }

    private void classifyByRules(List<Card> cards, Map<Long, Labels> baseline, Map<Long, Input> inputs) {
        for (var card : cards) {
            var labels = rules.classify(card);
            baseline.put(card.cardId(), labels);
            if (card.nameDesc() == null || card.nameDesc().isBlank()) {
                continue;
            }
            var axes = new ArrayList<String>();
            if (card.placeId() == null) {
                axes.add(REGION);
            }
            if (UNKNOWN.equals(labels.theme().key())) {
                axes.add(THEME);
            }
            if (!axes.isEmpty()) {
                inputs.put(card.cardId(), new Input(card.cardId(), card.category(), card.nameDesc(), axes));
            }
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
            // 인용문에 근거한 권역·테마 판단의 정확성은 G1 평가에서 확인한다.
            if (rules.options(axis).containsKey(key) && !span.isBlank()
                    && span.codePointCount(0, span.length()) <= 100 && input.nameDesc().contains(span)) {
                accepted.put(slot, Assignment.builder().key(key).origin("LLM").sourceSpan(span).build());
            }
        }
        return accepted;
    }
}
