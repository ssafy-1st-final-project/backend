package com.travelcanvas.backend.model.service.planner;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.travelcanvas.backend.exception.PlanConflictException;
import com.travelcanvas.backend.model.service.planner.Itinerary.Reason;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;
import com.travelcanvas.backend.model.service.planner.VisitRule.DayPin;
import com.travelcanvas.backend.model.service.planner.VisitRule.Order;
import com.travelcanvas.backend.model.service.planner.VisitRule.Preference;
import com.travelcanvas.backend.model.service.planner.VisitRule.Priority;
import com.travelcanvas.backend.model.service.planner.VisitRule.Stay;
import com.travelcanvas.backend.model.service.planner.VisitRule.TimeWindow;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import com.travelcanvas.backend.model.service.planner.VisitRule.WeatherRequirement;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/** 날짜·영업시간·해석 조건의 교집합은 탐색 전 한 번만 계산한다. */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class VisitRules {
    private final Map<Long, Visit> visits;
    private final List<Order> orders;

    List<Order> orders() {
        return orders;
    }

    record Slot(int start, int end) {
    }

    record Visit(int duration, Map<LocalDate, List<Slot>> slots, boolean required, int weight, Reason excluded) {
        int earliestStart(LocalDate date, int arrival) {
            int earliest = Integer.MAX_VALUE;
            for (var slot : slots.getOrDefault(date, List.of())) {
                int start = Math.max(arrival, slot.start());
                if (start + duration <= slot.end()) {
                    earliest = Math.min(earliest, start);
                }
            }
            return earliest;
        }
    }

    Visit get(Candidate card) {
        return visits.get(card.cardId());
    }

    static VisitRules compile(PlanningInput input) {
        var trip = input.trip();
        var byCard = input.rules().stream().collect(Collectors.groupingBy(VisitRule::cardId));
        var visits = new LinkedHashMap<Long, Visit>();
        var explicit = new ArrayList<Timing>();
        for (var card : trip.candidates()) {
            if (card.placeId() == null) {
                continue;
            }
            var items = byCard.getOrDefault(card.cardId(), List.of());
            var window = intersect(items);
            if (window.stay() != null) {
                explicit.add(window);
            }
            visits.put(card.cardId(), visit(trip, card, items, window, input.weather()));
        }
        var orders = input.rules().stream().filter(Order.class::isInstance).map(Order.class::cast)
                .filter(rule -> visits.containsKey(rule.cardId()) && visits.containsKey(rule.afterCardId()))
                .toList();
        VisitOrder.verify(orders, byCard, trip.dayCount());
        VisitCapacity.verify(explicit, trip.dayCount());
        return new VisitRules(Map.copyOf(visits), orders);
    }

    /** 같은 카드에 상반되는 활성 조건이 있으면 사용자가 끌 수 있도록 해당 ID만 반환한다. */
    private static <T extends VisitRule> T unique(List<VisitRule> items, Class<T> type, Function<T, ?> value) {
        T previous = null;
        for (var rule : items) {
            if (type.isInstance(rule)) {
                var current = type.cast(rule);
                if (previous != null && !value.apply(previous).equals(value.apply(current))) {
                    throw new PlanConflictException(List.of(previous.constraintId(), current.constraintId()));
                }
                previous = current;
            }
        }
        return previous;
    }

    private static Visit visit(Trip trip, Candidate card, List<VisitRule> items, Timing window,
                               Map<LocalDate, Weather> weather) {
        int duration = window.stay() == null ? card.duration() : window.stay().minutes();
        var forecast = unique(items, WeatherRequirement.class, WeatherRequirement::weather);
        var preferences = items.stream().filter(Priority.class::isInstance).map(Priority.class::cast)
                .map(Priority::preference).collect(Collectors.toSet());
        boolean required = preferences.contains(Preference.MUST_VISIT);
        boolean avoid = preferences.contains(Preference.AVOID);
        // 양수면 미배정 시, 음수면 방문 시 벌점이 생긴다. 필수 방문은 별도 중간 점수가 우선한다.
        int weight = avoid ? -1 : preferences.contains(Preference.NICE_TO_HAVE) ? 2 : 1;

        var slots = new HashMap<LocalDate, List<Slot>>();
        boolean open = false;
        boolean weatherMismatch = false;
        boolean forecastMissing = false;
        for (int day = 1; day <= trip.dayCount(); day++) {
            var date = trip.startDate().plusDays(day - 1L);
            var hours = card.hours().get(date);
            open |= !hours.isEmpty();
            if (window.pin() != null && window.pin().day() != day) {
                continue;
            }
            var available = new ArrayList<Slot>();
            for (var period : hours) {
                int start = Math.max(window.start(), Math.max(period.startMinute(), trip.activity().startMinute()));
                int end = Math.min(window.end(), Math.min(period.endMinute(), trip.activity().endMinute()));
                if (start + duration <= end) {
                    available.add(new Slot(start, end));
                }
            }
            if (available.isEmpty()) {
                continue;
            }
            if (forecast != null && forecast.weather() != weather.get(date)) {
                forecastMissing |= weather.get(date) == null;
                weatherMismatch = true;
            } else {
                slots.put(date, List.copyOf(available));
            }
        }
        Reason excluded = null;
        if (!open) {
            excluded = Reason.CLOSED;
        } else if (slots.isEmpty()) {
            excluded = forecastMissing ? Reason.WEATHER_UNKNOWN
                    : weatherMismatch ? Reason.WEATHER_MISMATCH : Reason.WINDOW_CONFLICT;
        } else if (avoid && !required) {
            excluded = Reason.USER_AVOID;
        }
        return new Visit(duration, Map.copyOf(slots), required, weight, excluded);
    }

    record Timing(DayPin pin, Stay stay, TimeWindow lower, TimeWindow upper) {
        int start() {
            return lower == null ? 0 : lower.window().startMinute();
        }

        int end() {
            return upper == null ? 1440 : upper.window().endMinute();
        }
    }

    /** 시간대 자체의 모순은 422, 영업시간이나 활동시간과 겹치지 않는 후보는 일반 제외다. */
    static Timing intersect(List<VisitRule> items) {
        var pin = unique(items, DayPin.class, DayPin::day);
        var stay = unique(items, Stay.class, Stay::minutes);
        int start = 0;
        int end = 1440;
        TimeWindow latest = null;
        TimeWindow earliest = null;
        for (var item : items) {
            if (item instanceof TimeWindow rule) {
                var window = rule.window();
                if (stay != null && window.startMinute() + stay.minutes() > window.endMinute()) {
                    throw new PlanConflictException(List.of(rule.constraintId(), stay.constraintId()));
                }
                // 같은 경계에서는 좁은 시간대를 골라 충돌과 무관한 넓은 시간대 ID를 빼 둔다.
                if (window.startMinute() > start || window.startMinute() == start && window.endMinute() <= end) {
                    start = window.startMinute();
                    latest = rule;
                }
                if (window.endMinute() < end || window.endMinute() == end && window.startMinute() >= start) {
                    end = window.endMinute();
                    earliest = rule;
                }
            }
        }
        if (start >= end) {
            throw new PlanConflictException(List.of(latest.constraintId(), earliest.constraintId()));
        }
        if (stay != null && start + stay.minutes() > end) {
            throw new PlanConflictException(List.of(
                    latest.constraintId(), earliest.constraintId(), stay.constraintId()));
        }
        return new Timing(pin, stay, latest, earliest);
    }

    boolean canInsert(long cardId, int position, Map<Long, Integer> positions) {
        for (var order : orders) {
            long before = order.cardId();
            long after = order.afterCardId();
            if (before == cardId && positions.getOrDefault(after, Integer.MAX_VALUE) < position
                    || after == cardId && positions.getOrDefault(before, -1) >= position) {
                return false;
            }
        }
        return true;
    }
}
