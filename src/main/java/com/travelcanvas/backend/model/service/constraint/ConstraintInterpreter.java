package com.travelcanvas.backend.model.service.constraint;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
    private final ConstraintPrompt prompt;
    private final AiCallRunner calls;
    private final JsonMapper json;
    private final AiTracing tracing;

    public record Result(List<Condition> conditions, String reason, String traceId, String spanId) {
    }

    /** 카테고리 기본값은 검증된 체류시간이 있는 카드에서만 대체한다. */
    public Result interpret(long boardId, List<Input> inputs, int tripDays) {
        try (var trace = tracing.start("plan")) {
            trace.count("candidate_count", inputs.size());
            var defaults = new LinkedHashMap<Long, Condition>();
            try (var step = trace.step("category-rules")) {
                for (var card : inputs) {
                    var minutes = CategoryRules.stayMinutes(card.category());
                    defaults.put(card.cardId(),
                            new Condition("DURATION", card.cardId(), Map.of("minutes", minutes), null));
                }
            }
            boolean hasText = inputs.stream().anyMatch(card -> card.nameDesc() != null && !card.nameDesc().isBlank());
            if (!hasText || model.isEmpty()) {
                String reason = hasText ? "AI_DISABLED" : "NO_TEXT";
                trace.outcome(reason);
                return new Result(List.copyOf(defaults.values()), reason, trace.traceId(), trace.spanId());
            }
            var conditions = new ArrayList<Condition>();
            var activeModel = model.orElseThrow();
            String reason = null;
            String payload = json.writeValueAsString(inputs);
            for (int attempt = 0; attempt < 2; attempt++) {
                String system = attempt == 0 ? prompt.system : prompt.system + RETRY;
                var request = new AiCallRunner.Request(boardId, "INTERPRET", activeModel, ConstraintPrompt.FILE,
                        prompt.hash(system), system, prompt.schema, ConstraintPrompt.MAX_OUTPUT, payload);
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
            trace.outcome(reason == null ? "AI" : reason);
            return new Result(List.copyOf(conditions), reason, trace.traceId(), trace.spanId());
        }
    }
}
