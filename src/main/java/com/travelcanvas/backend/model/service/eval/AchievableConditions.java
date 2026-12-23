package com.travelcanvas.backend.model.service.eval;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;
import com.travelcanvas.backend.model.service.planner.VisitRule;
import com.travelcanvas.backend.model.service.planner.VisitRule.Preference;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;

/** DEV 정답으로 동시에 지킬 수 있는 조건 수와 실제 일정에서 함께 지킨 조건 수를 독립적으로 계산한다. */
public record AchievableConditions(int reflected, int possible) {
    // 위치가 있는 DEV 후보는 현재 최대 8장이다. 부분집합 탐색을 큰 입력에 적용하지 않는다.
    private static final int MAX_CANDIDATES = 12;

    /** 정답 자체가 모순되거나 탐색 범위를 넘으면 측정하지 않는다. 분모가 0인 결과와 구분한다. */
    public static Optional<AchievableConditions> measure(PlanningInput truth, Itinerary plan) {
        var trip = truth.trip();
        var cards = trip.candidates().stream().filter(card -> card.placeId() != null).toList();
        if (cards.size() > MAX_CANDIDATES) {
            return Optional.empty();
        }
        var bits = new HashMap<Long, Integer>();
        for (int i = 0; i < cards.size(); i++) {
            bits.put(cards.get(i).cardId(), 1 << i);
        }
        var byCard = truth.rules().stream().collect(Collectors.groupingBy(VisitRule::cardId));
        var expected = new ArrayList<Visit>();
        var actual = new ArrayList<Visit>();
        for (var card : cards) {
            var visit = prepare(truth, card, byCard.getOrDefault(card.cardId(), List.of()), bits);
            if (visit.isEmpty()) {
                return Optional.empty();
            }
            expected.add(visit.get());
            actual.add(visit.get().atRecordedTime(card.cardId(), plan));
        }
        return Optional.of(new AchievableConditions(maximum(trip, actual), maximum(trip, expected)));
    }

    /** 날짜·날씨·시간·체류를 한 방문 안에서 모두 지킬 수 있는 구간만 남긴다. */
    private static Optional<Visit> prepare(PlanningInput truth, Candidate card, List<VisitRule> rules,
                                           Map<Long, Integer> bits) {
        int day = 0;
        int stay = 0;
        Weather weather = null;
        int start = 0;
        int end = 1440;
        int successors = 0;
        int avoided = 0;
        int points = 0;
        for (var rule : rules) {
            switch (rule) {
                case VisitRule.DayPin pin -> {
                    if (day != 0 && day != pin.day()) {
                        return Optional.empty();
                    }
                    day = pin.day();
                }
                case VisitRule.Stay duration -> {
                    if (stay != 0 && stay != duration.minutes()) {
                        return Optional.empty();
                    }
                    stay = duration.minutes();
                }
                case VisitRule.WeatherRequirement forecast -> {
                    if (weather != null && weather != forecast.weather()) {
                        return Optional.empty();
                    }
                    weather = forecast.weather();
                }
                case VisitRule.TimeWindow timed -> {
                    start = Math.max(start, timed.window().startMinute());
                    end = Math.min(end, timed.window().endMinute());
                }
                case VisitRule.Order order -> {
                    successors |= bits.getOrDefault(order.afterCardId(), 0);
                    continue;
                }
                case VisitRule.Priority priority -> {
                    if (priority.preference() == Preference.AVOID) {
                        avoided++;
                        continue;
                    }
                }
            }
            points++;
        }
        if (start >= end || start + stay > end) {
            return Optional.empty();
        }
        var trip = truth.trip();
        int minutes = stay == 0 ? card.duration() : stay;
        var slots = new ArrayList<Slot>();
        for (int d = 1; d <= trip.dayCount(); d++) {
            var date = trip.startDate().plusDays(d - 1L);
            if ((day != 0 && day != d) || (weather != null && weather != truth.weather().get(date))) {
                continue;
            }
            for (var hours : card.hours().get(date)) {
                int first = Math.max(start, Math.max(hours.startMinute(), trip.activity().startMinute()));
                int last = Math.min(end, Math.min(hours.endMinute(), trip.activity().endMinute()));
                if (first + minutes <= last) {
                    slots.add(new Slot(date, first, last, minutes));
                }
            }
        }
        return Optional.of(new Visit(card.placeId(), successors, points, avoided, slots));
    }

    private record Slot(LocalDate date, int start, int end, int minutes) {
    }

    private record Visit(long place, int successors, int points, int avoided, List<Slot> slots) {
        /** 방문 시각이 정답의 일부만 만족해도 나머지 조건이나 연결된 순서에 점수를 주지 않는다. */
        Visit atRecordedTime(long id, Itinerary plan) {
            for (var day : plan.days()) {
                for (var stop : day.stops()) {
                    if (stop.cardId() == id) {
                        int start = stop.arriveAt().toSecondOfDay() / 60;
                        int end = stop.departAt().toSecondOfDay() / 60;
                        var fixed = slots.stream().filter(slot -> slot.date().equals(day.date())
                                && start >= slot.start() && end <= slot.end() && end - start == slot.minutes())
                                .map(slot -> new Slot(day.date(), start, end, slot.minutes())).toList();
                        return new Visit(place, successors, points, 0, fixed);
                    }
                }
            }
            boolean excluded = plan.exclusions().stream().anyMatch(item -> item.cardId() == id);
            return new Visit(place, successors, points, excluded ? avoided : 0, List.of());
        }

        int earliestEnd(LocalDate date, int arrival) {
            int best = Integer.MAX_VALUE;
            for (var slot : slots) {
                int end = Math.max(arrival, slot.start()) + slot.minutes();
                if (date.equals(slot.date()) && end <= slot.end()) {
                    best = Math.min(best, end);
                }
            }
            return best;
        }
    }

    /** 날짜·방문 집합·마지막 장소가 같으면 더 일찍 떠나는 경로가 이후의 모든 선택을 포함한다. */
    private static int maximum(Trip trip, List<Visit> visits) {
        int lodging = visits.size();
        var returned = new boolean[1 << lodging];
        returned[0] = true;
        for (int d = 0; d < trip.dayCount(); d++) {
            var date = trip.startDate().plusDays(d);
            var earliest = new int[returned.length][lodging + 1];
            // 전날까지 숙소에 돌아온 집합에서만 오늘의 이동을 시작한다. 하루를 비워도 된다.
            for (int mask = 0; mask < returned.length; mask++) {
                Arrays.fill(earliest[mask], Integer.MAX_VALUE);
                if (returned[mask]) {
                    earliest[mask][lodging] = trip.activity().startMinute();
                }
            }
            for (int mask = 0; mask < returned.length; mask++) {
                for (int last = 0; last <= lodging; last++) {
                    int time = earliest[mask][last];
                    if (time == Integer.MAX_VALUE) {
                        continue;
                    }
                    long from = last == lodging ? trip.lodgingId() : visits.get(last).place();
                    if (time + trip.travel(from, trip.lodgingId()) <= trip.activity().endMinute()) {
                        returned[mask] = true;
                    }
                    for (int i = 0; i < visits.size(); i++) {
                        var next = visits.get(i);
                        // 이미 방문했거나 이곳보다 나중에 가야 할 장소를 먼저 방문했다.
                        if ((mask & ((1 << i) | next.successors())) != 0) {
                            continue;
                        }
                        int end = next.earliestEnd(date, time + trip.travel(from, next.place()));
                        int added = mask | (1 << i);
                        earliest[added][i] = Math.min(earliest[added][i], end);
                    }
                }
            }
        }
        int best = 0;
        for (int mask = 0; mask < returned.length; mask++) {
            if (returned[mask]) {
                int score = 0;
                for (int i = 0; i < visits.size(); i++) {
                    var visit = visits.get(i);
                    score += (mask & (1 << i)) == 0 ? visit.avoided()
                            : visit.points() + Integer.bitCount(mask & visit.successors());
                }
                best = Math.max(best, score);
            }
        }
        return best;
    }
}
