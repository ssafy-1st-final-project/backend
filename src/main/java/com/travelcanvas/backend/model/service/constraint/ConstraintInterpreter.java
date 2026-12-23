package com.travelcanvas.backend.model.service.constraint;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.travelcanvas.backend.model.dao.ConstraintMapper.Candidate;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
public class ConstraintInterpreter {
    private static final String RETRY = "\n이전 응답의 JSON 스키마가 잘못됐다. 필수 필드와 자료형, 허용된 조건 유형을 다시 확인한다.";
    private final Optional<ConstraintModel> model;
    private final ConstraintValidator validator;
    private final ConstraintPrompts prompts;
    private final AiCallRunner calls;
    private final JsonMapper json;

    public record Result(List<Condition> conditions, String reason) {
    }

    /** 카테고리 기본값은 검증된 체류시간이 있는 카드에서만 대체한다. */
    public Result interpret(long boardId, List<Candidate> candidates, int tripDays, AiTracing.Trace trace) {
        trace.count("candidate_count", candidates.size());
        var defaults = new LinkedHashMap<Long, Condition>();
        try (var step = trace.step("category-rules")) {
            for (var card : candidates) {
                var minutes = CategoryRules.stayMinutes(card.category());
                defaults.put(card.cardId(),
                        new Condition("DURATION", card.cardId(), Map.of("minutes", minutes), null));
            }
        }
        var inputs = ConstraintModel.inputs(candidates);
        boolean hasText = inputs.stream().anyMatch(Input::hasText);
        if (!hasText || model.isEmpty()) {
            String reason = hasText ? "AI_DISABLED" : "NO_TEXT";
            return new Result(List.copyOf(defaults.values()), reason);
        }
        var conditions = new ArrayList<Condition>();
        var activeModel = model.orElseThrow();
        String reason = null;
        String payload = json.writeValueAsString(inputs);
        // 재시도 도중 운영 라벨이나 캐시가 바뀌어도 같은 버전에 안내만 덧붙인다.
        var prompt = prompts.production();
        for (int attempt = 0; attempt < 2; attempt++) {
            var attemptPrompt = attempt == 0 ? prompt : prompt.append(RETRY);
            var request = attemptPrompt.request(boardId, activeModel, payload);
            var result = calls.run(trace, request,
                    (raw, step) -> validator.validate(raw, inputs, tripDays, step));
            reason = result.reason();
            if (result.value() != null) {
                conditions.addAll(result.value());
                break;
            }
            if (!"INVALID_OUTPUT".equals(reason)) {
                break;
            }
        }
        for (var condition : conditions) {
            if ("DURATION".equals(condition.type())) {
                defaults.remove(condition.cardId());
            }
        }
        conditions.addAll(defaults.values());
        return new Result(List.copyOf(conditions), reason);
    }
}
