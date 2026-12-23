package com.travelcanvas.backend.model.service.benchmark.plan;

import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.benchmark.DevDataset;
import com.travelcanvas.backend.model.service.benchmark.DevScenario;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanConditions.Rule;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompts.Snapshot;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator.Validation;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Trace;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
class PlanGateway {
    private static final JsonMapper ARCHIVE = JsonMapper.builder()
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final Optional<ConstraintModel> interpreter;
    private final AiCallRunner calls;
    private final ConstraintValidator validator;
    private final JsonMapper json;

    /** 서비스와 같은 모델, 요청 형식, 검증기를 쓴다. 평가에서는 실패 후 자동으로 재결제하지 않는다. */
    AiCallRunner.Result<PlanConditions> interpret(DevScenario scenario, String mode, String selectedModel,
                                                 Trace trace, Snapshot prompt) {
        var cards = scenario.inputs();
        if (cards.stream().noneMatch(ConstraintModel.Input::hasText)) {
            return new AiCallRunner.Result<>(null, "NO_TEXT");
        }
        String payload = json.writeValueAsString(cards);
        int days = scenario.trip().dayCount();
        if ("FIXED".equals(mode)) {
            var raw = json.writeValueAsString(scenario.fixedResponse());
            try (var generation = trace.generation("INTERPRET", "FIXED", ConstraintPrompt.FILE, prompt.hash())) {
                generation.prompt(prompt.name(), null, "FIXED");
                generation.content(payload, raw);
            }
            try (var step = trace.step("validate")) {
                try {
                    var validation = validator.inspect(raw, cards, days, step);
                    var result = accepted(scenario, validation, trace, prompt, "FIXED");
                    return new AiCallRunner.Result<>(result, null);
                } catch (IllegalArgumentException | JacksonException ex) {
                    step.fail();
                    return new AiCallRunner.Result<>(null, "INVALID_OUTPUT");
                }
            }
        }
        if (!"LIVE".equals(mode) || interpreter.isEmpty()) {
            return new AiCallRunner.Result<>(null, "AI_DISABLED");
        }
        if (prompt == null || prompt.version() == null || !"LANGFUSE".equals(prompt.source())) {
            return new AiCallRunner.Result<>(null, "PROMPT_UNAVAILABLE");
        }
        var model = ConstraintModel.select(interpreter.orElseThrow(), selectedModel);
        return calls.run(trace, prompt.request(0, model, payload), true, (raw, step) ->
                accepted(scenario, validator.inspect(raw, cards, days, step), trace, prompt, model.name()));
    }

    private PlanConditions accepted(DevScenario scenario, Validation validation, Trace trace,
                                    Snapshot prompt, String model) {
        var rules = validation.conditions().stream().filter(c -> !"UNSUPPORTED".equals(c.type()))
                .map(Rule::from).distinct().toList();
        return new PlanConditions(scenario.id(), inputHash(scenario), trace.traceId(), model, prompt.hash(),
                validation.proposed(), validation.rejectedEvidence(), rules, prompt.name(), prompt.version(),
                "FIXED".equals(model) ? "FIXED" : prompt.source());
    }

    /** 해석과 해당 호출의 버전 정보를 함께 검증한다. 이전 버전은 당시 저장한 필드만으로 검사한다. */
    String archive(PlanConditions conditions) {
        var node = ARCHIVE.valueToTree(conditions).asObject();
        node.put("interpretationHash", DevDataset.digest(ARCHIVE.writeValueAsString(node)));
        return ARCHIVE.writeValueAsString(node);
    }

    PlanConditions restore(DevScenario scenario, String saved) {
        var node = ARCHIVE.readTree(saved).asObject();
        var hash = node.remove("interpretationHash");
        if (hash == null || !DevDataset.digest(ARCHIVE.writeValueAsString(node)).equals(hash.asString())) {
            throw new IllegalArgumentException("저장된 해석 JSON의 해시가 일치하지 않습니다.");
        }
        if (!node.has("promptName") && !node.has("promptVersion") && !node.has("promptSource")) {
            // 원본 해시를 확인한 뒤 구버전에 없던 필드만 비워 읽는다.
            node.putNull("promptName").putNull("promptVersion").putNull("promptSource");
        }
        var result = ARCHIVE.treeToValue(node, PlanConditions.class);
        if (!scenario.id().equals(result.scenario()) || !inputHash(scenario).equals(result.inputHash())) {
            throw new IllegalArgumentException("저장된 해석과 고정 입력이 일치하지 않습니다.");
        }
        return result.normalized();
    }

    /** 예전 실행도 재생할 수 있도록 원래 여행 입력 해시의 필드와 순서를 유지한다. */
    private String inputHash(DevScenario scenario) {
        var input = new LinkedHashMap<String, Object>();
        input.put("cards", scenario.candidates().stream().map(ConstraintModel.Input::from).toList());
        input.put("trip", scenario.trip());
        input.put("weather", scenario.weather());
        input.put("defaultStayMinutes", scenario.trip().candidates().stream()
                .collect(Collectors.toMap(Trip.Candidate::cardId, Trip.Candidate::duration)));
        return DevDataset.digest(ARCHIVE.writeValueAsString(input));
    }
}
