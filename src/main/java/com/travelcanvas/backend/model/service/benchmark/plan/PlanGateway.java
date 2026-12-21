package com.travelcanvas.backend.model.service.benchmark.plan;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.ai.AiModel;
import com.travelcanvas.backend.model.service.benchmark.DevScenario;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanConditions.Rule;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanPrompts.Prompt;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Step;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Trace;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
class PlanGateway {
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final PlanPrompts prompts;
    private final Optional<ConstraintModel> interpreter;
    private final Optional<PlanModels> models;
    private final AiCallRunner calls;
    private final ConstraintValidator validator;

    record Joint(PlanConditions conditions, Itinerary itinerary) {
    }

    private record Schedule(List<Itinerary.Day> days, List<Itinerary.Exclusion> exclusions) {
        Itinerary itinerary() {
            // 일자·이동·중복 등 내용 오류는 그대로 독립 채점기에 넘긴다.
            return new Itinerary(days, exclusions, null);
        }
    }

    /** A1의 두 출력은 같은 응답에서 분리하며 어느 한쪽도 재요청하거나 보정하지 않는다. */
    AiCallRunner.Result<Joint> joint(DevScenario scenario, String mode, Trace trace) {
        var cards = cards(scenario);
        var prompt = prompts.oneShot();
        var model = models.map(PlanModels::oneShot);
        var fixed = Map.of("interpretation", scenario.fixedResponse(), "plan", scenario.fixedPlan());
        return call(mode, trace, prompt, model, payload(scenario, cards, null), fixed, (raw, step) -> {
            if (raw.size() != 2) {
                throw new IllegalArgumentException("INVALID_OUTPUT");
            }
            var interpreted = validate(scenario, cards, raw.required("interpretation"), step, prompt,
                    modelName(mode, model));
            return new Joint(interpreted, parsePlan(raw.required("plan")));
        });
    }

    /** A4와 A2가 처음 실행될 때만 호출한다. 비용이 불명확한 실패는 자동 재시도하지 않는다. */
    AiCallRunner.Result<PlanConditions> interpret(DevScenario scenario, String mode, Trace trace) {
        var cards = cards(scenario);
        var prompt = prompts.interpret();
        return call(mode, trace, prompt, interpreter, JSON.writeValueAsString(cards), scenario.fixedResponse(),
                (raw, step) -> validate(scenario, cards, raw, step, prompt, modelName(mode, interpreter)));
    }

    AiCallRunner.Result<Itinerary> plan(DevScenario scenario, String mode, PlanConditions conditions, Trace trace) {
        var input = payload(scenario, cards(scenario), conditions);
        return call(mode, trace, prompts.plan(), models.map(PlanModels::plan), input, scenario.fixedPlan(),
                (raw, step) -> parsePlan(raw));
    }

    private Itinerary parsePlan(JsonNode node) {
        if (!node.isObject()) {
            throw new IllegalArgumentException("INVALID_OUTPUT");
        }
        return JSON.treeToValue(node, Schedule.class).itinerary();
    }

    private PlanConditions validate(DevScenario scenario, List<Input> cards, JsonNode raw, Step step,
                                    Prompt prompt, String model) {
        var result = validator.inspect(JSON.writeValueAsString(raw), cards, scenario.trip().dayCount(), step);
        var conditions = result.conditions().stream().filter(c -> !"UNSUPPORTED".equals(c.type()))
                .map(Rule::from).distinct().toList();
        return new PlanConditions(scenario.id(), inputHash(scenario), step.traceId(), model, prompt.hash(),
                result.proposed(), result.rejectedEvidence(), conditions);
    }

    /** 원본 입력 해시와 별도로 해석 값이 저장 이후 달라졌는지 검사한다. */
    String archive(PlanConditions conditions) {
        var node = JSON.valueToTree(conditions).asObject();
        node.put("interpretationHash", PlanPrompts.digest(JSON.writeValueAsString(node)));
        return JSON.writeValueAsString(node);
    }

    PlanConditions restore(DevScenario scenario, String saved) {
        var node = JSON.readTree(saved).asObject();
        var hash = node.remove("interpretationHash");
        if (hash == null || !PlanPrompts.digest(JSON.writeValueAsString(node)).equals(hash.asString())) {
            throw new IllegalArgumentException("저장된 해석 JSON의 해시가 일치하지 않습니다.");
        }
        var result = JSON.treeToValue(node, PlanConditions.class);
        if (!scenario.id().equals(result.scenario()) || !inputHash(scenario).equals(result.inputHash())) {
            throw new IllegalArgumentException("저장된 해석과 고정 입력이 일치하지 않습니다.");
        }
        return result;
    }

    private String inputHash(DevScenario scenario) {
        return PlanPrompts.digest(payload(scenario, cards(scenario), null));
    }

    private List<Input> cards(DevScenario scenario) {
        return scenario.trip().candidates().stream().map(card -> {
            var text = scenario.texts().get(card.cardId());
            return new Input(card.cardId(), card.category(), text.nameDesc(), text.placeName());
        }).toList();
    }

    private String payload(DevScenario scenario, List<Input> cards, PlanConditions conditions) {
        var input = new LinkedHashMap<String, Object>();
        input.put("cards", cards);
        input.put("trip", scenario.trip());
        input.put("weather", scenario.weather());
        input.put("defaultStayMinutes", scenario.trip().candidates().stream()
                .collect(Collectors.toMap(Trip.Candidate::cardId, Trip.Candidate::duration)));
        if (conditions != null) {
            input.put("conditions", conditions.conditions());
        }
        return JSON.writeValueAsString(input);
    }

    private String modelName(String mode, Optional<? extends AiModel> model) {
        return "FIXED".equals(mode) ? "FIXED" : model.orElseThrow().name();
    }

    /** 고정 응답은 비용 장부를 거치지 않고 실모델과 동일한 형식·근거 검사를 받는다. */
    private <T> AiCallRunner.Result<T> call(String mode, Trace trace, Prompt prompt, Optional<? extends AiModel> model,
                                            String payload, Object fixed, BiFunction<JsonNode, Step, T> parse) {
        if ("FIXED".equals(mode)) {
            var raw = JSON.writeValueAsString(fixed);
            try (var generation = trace.generation(prompt.purpose(), "FIXED", prompt.file(), prompt.hash())) {
                generation.content(payload, raw);
            }
            try (var step = trace.step("validate")) {
                try {
                    return new AiCallRunner.Result<>(parse.apply(JSON.readTree(raw), step), null);
                } catch (IllegalArgumentException | JacksonException ex) {
                    step.fail();
                    return new AiCallRunner.Result<>(null, "INVALID_OUTPUT");
                }
            }
        }
        if (!"LIVE".equals(mode) || model.isEmpty()) {
            return new AiCallRunner.Result<>(null, "AI_DISABLED");
        }
        var request = new AiCallRunner.Request(0, prompt.purpose(), model.get(), prompt.file(), prompt.hash(),
                prompt.system(), prompt.schema(), ConstraintPrompt.MAX_OUTPUT, payload);
        return calls.run(trace, request, true, (raw, step) -> parse.apply(JSON.readTree(raw), step));
    }
}
