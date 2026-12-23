package com.travelcanvas.backend.model.service.benchmark.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.benchmark.DevScenario;
import com.travelcanvas.backend.model.service.constraint.Condition;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.itinerary.VisitRuleMapper;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.VisitRule;
import tools.jackson.databind.json.JsonMapper;

/** 검증된 명시 조건만 저장한다. 설명·인용·카테고리 기본값을 보관하거나 채점 분모에 넣지 않는다. */
record PlanConditions(String scenario, String inputHash, String traceId, String model, String promptHash,
                      int proposed, int rejectedEvidence, List<Rule> conditions,
                      String promptName, Integer promptVersion, String promptSource) {
    record Rule(String type, long cardId, Map<String, Object> params) {
        static Rule from(Condition item) {
            var normalized = item.normalized();
            return new Rule(normalized.type(), normalized.cardId(), normalized.params());
        }
    }

    PlanConditions {
        conditions = List.copyOf(conditions);
        if (proposed < 0 || rejectedEvidence < 0 || proposed - conditions.size() < rejectedEvidence
                || Set.copyOf(conditions).size() != conditions.size()) {
            throw new IllegalArgumentException("해석 제안·통과·근거 오류 건수가 맞지 않습니다.");
        }
    }

    boolean exceedsEvidenceLimit() {
        return rejectedEvidence * 20L > proposed;
    }

    /** 과거 해석 파일은 원본 해시를 확인한 뒤 현재의 시간대 기준으로 한 번만 센다. */
    PlanConditions normalized() {
        var rules = conditions.stream().map(rule -> Rule.from(
                new Condition(rule.type(), rule.cardId(), rule.params(), null))).distinct().toList();
        return new PlanConditions(scenario, inputHash, traceId, model, promptHash, proposed, rejectedEvidence,
                rules, promptName, promptVersion, promptSource);
    }

    /** 저장본도 현재의 참조·자료형·일차 범위를 재검사한다. */
    static PlanningInput planningInput(DevScenario scenario, List<Rule> conditions,
                                       JsonMapper json, ConstraintValidator validator) {
        var trip = scenario.trip();
        var ids = trip.candidates().stream().map(Trip.Candidate::cardId).collect(Collectors.toSet());
        var rules = new ArrayList<VisitRule>();
        for (var item : conditions) {
            validator.validateParams(item.type(), item.params(), trip.dayCount());
            var rule = VisitRuleMapper.from(rules.size() + 1L, item.cardId(), item.type(),
                    json.valueToTree(item.params()));
            if (!ids.contains(item.cardId()) || rule instanceof VisitRule.Order order
                    && (order.cardId() == order.afterCardId() || !ids.contains(order.afterCardId()))) {
                throw new IllegalArgumentException("명시 조건의 대상 후보를 확인하세요.");
            }
            rules.add(rule);
        }
        return new PlanningInput(trip, rules, scenario.weather());
    }
}
