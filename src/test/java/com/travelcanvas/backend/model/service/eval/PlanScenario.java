package com.travelcanvas.backend.model.service.eval;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.constraint.FixedInterpretation;
import com.travelcanvas.backend.model.service.eval.PlanEvaluation.Options;
import com.travelcanvas.backend.model.service.itinerary.VisitRuleMapper;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.VisitRule;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

record PlanScenario(String id, Trip trip, Map<LocalDate, Weather> weather, Map<Long, Text> texts,
                    JsonNode fixedResponse) {
    private record Dataset(AiTracing.Source dataOrigin, List<PlanScenario> scenarios) {
    }

    record Text(String nameDesc, String placeName) {
    }

    PlanScenario {
        Options.checkId(id);
        weather = Map.copyOf(weather);
        texts = texts == null ? Map.of() : Map.copyOf(texts);
        var ids = trip.candidates().stream().map(Trip.Candidate::cardId).collect(Collectors.toSet());
        if (ids.isEmpty() || !ids.containsAll(texts.keySet())) {
            throw new IllegalArgumentException("후보와 설명의 카드 ID를 확인하세요.");
        }
    }

    /** 선택한 ID가 없거나 중복된 시나리오가 있으면 일부만 실행하지 않는다. */
    static List<PlanScenario> read(JsonMapper json, String dataset, Set<String> selected) {
        Dataset data;
        try {
            data = json.treeToValue(json.readTree(dataset), Dataset.class);
        } catch (JacksonException ex) {
            // 역직렬화 오류에 포함될 수 있는 카드 원문은 출력하지 않는다.
            throw new IllegalArgumentException("시나리오 JSON의 형식과 여행 입력을 확인하세요.");
        }
        if (data == null || data.dataOrigin() != AiTracing.Source.TEAM_SYNTHETIC
                || data.scenarios() == null || data.scenarios().isEmpty()) {
            throw new IllegalArgumentException("팀 합성 시나리오가 필요합니다.");
        }
        var ids = new HashSet<String>();
        for (var scenario : data.scenarios()) {
            if (scenario == null || !ids.add(scenario.id())) {
                throw new IllegalArgumentException("시나리오 누락 또는 ID 중복입니다.");
            }
        }
        if (!ids.containsAll(selected)) {
            throw new IllegalArgumentException("선택한 시나리오가 데이터셋에 없습니다.");
        }
        return data.scenarios().stream().filter(s -> selected.isEmpty() || selected.contains(s.id())).toList();
    }

    FixedInterpretation interpret(JsonMapper json, AiTracing.Trace trace) throws IOException {
        var cards = trip.candidates().stream().map(card -> {
            var text = texts.getOrDefault(card.cardId(), new Text(null, null));
            return new Input(card.cardId(), card.category(), text.nameDesc(), text.placeName());
        }).toList();
        return FixedInterpretation.run(json, cards, trip.dayCount(), fixedResponse, trace);
    }

    /** A2는 검증된 명시 조건만 받는다. 기본 체류시간은 A0와 마찬가지로 후보에서 계산한다. */
    PlanningInput planningInput(JsonMapper json, FixedInterpretation interpretation) {
        var validator = new ConstraintValidator(json);
        var cards = trip.candidates().stream().map(Trip.Candidate::cardId).collect(Collectors.toSet());
        var rules = new ArrayList<VisitRule>();
        for (var item : interpretation.conditions()) {
            validator.validateParams(item.type(), item.params(), trip.dayCount());
            var rule = VisitRuleMapper.from(rules.size() + 1L, item.cardId(), item.type(),
                    json.valueToTree(item.params()));
            if (!cards.contains(rule.cardId()) || rule instanceof VisitRule.Order order
                    && (!cards.contains(order.afterCardId()) || order.cardId() == order.afterCardId())) {
                throw new IllegalArgumentException("조건이 참조하는 카드 ID를 확인하세요.");
            }
            rules.add(rule);
        }
        return new PlanningInput(trip, rules, weather);
    }
}
