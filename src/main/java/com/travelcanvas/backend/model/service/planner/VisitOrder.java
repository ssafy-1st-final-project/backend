package com.travelcanvas.backend.model.service.planner;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.exception.PlanConflictException;
import com.travelcanvas.backend.model.service.planner.VisitRule.DayPin;
import com.travelcanvas.backend.model.service.planner.VisitRule.Order;
import com.travelcanvas.backend.model.service.planner.VisitRule.Stay;
import com.travelcanvas.backend.model.service.planner.VisitRule.TimeWindow;

final class VisitOrder {
    private static final int DAY_MINUTES = 1440;

    private VisitOrder() {
    }

    /** 위상 순서로 선행 방문 중 가장 늦은 종료 시각을 여행 첫날 자정부터 분 단위로 전파한다. */
    static void verify(List<Order> orders, Map<Long, List<VisitRule>> byCard, int dayCount) {
        var outgoing = new HashMap<Long, List<Order>>();
        var incoming = new LinkedHashMap<Long, Integer>();
        for (var order : orders) {
            outgoing.computeIfAbsent(order.cardId(), id -> new ArrayList<>()).add(order);
            incoming.putIfAbsent(order.cardId(), 0);
            incoming.merge(order.afterCardId(), 1, Integer::sum);
        }
        var ready = new ArrayDeque<Long>();
        incoming.forEach((id, count) -> {
            if (count == 0) {
                ready.add(id);
            }
        });
        int limit = dayCount * DAY_MINUTES;
        var earliest = new HashMap<Long, Integer>();
        var previous = new HashMap<Long, Order>();
        while (!ready.isEmpty()) {
            long id = ready.remove();
            int end = earliestEnd(byCard.getOrDefault(id, List.of()), earliest.getOrDefault(id, 0));
            if (end > limit) {
                throw conflict(id, previous, byCard, limit);
            }
            for (var edge : outgoing.getOrDefault(id, List.of())) {
                long next = edge.afterCardId();
                if (end > earliest.getOrDefault(next, 0)) {
                    previous.put(next, edge);
                    earliest.put(next, end);
                }
                if (incoming.merge(next, -1, Integer::sum) == 0) {
                    ready.add(next);
                }
            }
        }
        if (incoming.values().stream().anyMatch(count -> count > 0)) {
            throw cycle(orders, incoming);
        }
    }

    /** 명시한 체류시간이 없으면 선후를 구분할 1분만 쓴다. 기본 체류·이동·영업시간은 미배정 사유다. */
    private static int earliestEnd(List<VisitRule> rules, int arrival) {
        var window = VisitRules.intersect(rules);
        int duration = window.stay() == null ? 1 : window.stay().minutes();
        int day = window.pin() == null ? arrival / DAY_MINUTES : window.pin().day() - 1;
        int start = day * DAY_MINUTES + window.start();
        int end = Math.max(start, arrival) + duration;
        if (end <= day * DAY_MINUTES + window.end()) {
            return end;
        }
        return window.pin() == null ? start + DAY_MINUTES + duration : Integer.MAX_VALUE;
    }

    /** 충돌 경로만 다시 확인해, 없어도 충돌하는 조건은 응답에서 뺀다. */
    private static PlanConflictException conflict(long card, Map<Long, Order> previous,
                                                  Map<Long, List<VisitRule>> byCard, int limit) {
        var path = new ArrayDeque<List<VisitRule>>();
        while (true) {
            var rules = new ArrayList<VisitRule>();
            for (var rule : byCard.getOrDefault(card, List.of())) {
                if (rule instanceof DayPin || rule instanceof TimeWindow || rule instanceof Stay) {
                    rules.add(rule);
                }
            }
            path.addFirst(rules);
            var edge = previous.get(card);
            if (edge == null) {
                break;
            }
            rules.add(edge);
            card = edge.cardId();
        }
        var ids = new ArrayList<Long>();
        for (var rules : path) {
            for (var rule : List.copyOf(rules)) {
                rules.remove(rule);
                if (fits(path, limit)) {
                    rules.add(rule);
                    ids.add(rule.constraintId());
                }
            }
        }
        return new PlanConflictException(ids);
    }

    private static boolean fits(ArrayDeque<List<VisitRule>> path, int limit) {
        int end = 0;
        for (var rules : path) {
            // 선행 간선을 뺀 지점부터는 첫날부터 독립적으로 방문할 수 있다.
            int arrival = rules.stream().anyMatch(Order.class::isInstance) ? end : 0;
            end = earliestEnd(rules, arrival);
            if (end > limit) {
                return false;
            }
        }
        return true;
    }

    /** 처리되지 않은 간선을 거꾸로 따라가 처음 반복된 카드부터 순환에 속한 조건만 고른다. */
    private static PlanConflictException cycle(List<Order> orders, Map<Long, Integer> incoming) {
        var previous = new LinkedHashMap<Long, Order>();
        for (var order : orders) {
            if (incoming.get(order.cardId()) > 0) {
                previous.putIfAbsent(order.afterCardId(), order);
            }
        }
        var positions = new HashMap<Long, Integer>();
        var ids = new ArrayList<Long>();
        long card = previous.firstEntry().getKey();
        while (!positions.containsKey(card)) {
            positions.put(card, ids.size());
            var edge = previous.get(card);
            ids.add(edge.constraintId());
            card = edge.cardId();
        }
        return new PlanConflictException(ids.subList(positions.get(card), ids.size()));
    }
}
