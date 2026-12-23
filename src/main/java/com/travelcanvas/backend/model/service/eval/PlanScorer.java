package com.travelcanvas.backend.model.service.eval;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.planner.DayBalance;
import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.Itinerary.Reason;
import com.travelcanvas.backend.model.service.planner.Itinerary.Score;
import com.travelcanvas.backend.model.service.planner.Itinerary.Stop;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;
import com.travelcanvas.backend.model.service.planner.VisitRule;
import com.travelcanvas.backend.model.service.planner.VisitRule.DayPin;
import com.travelcanvas.backend.model.service.planner.VisitRule.Order;
import com.travelcanvas.backend.model.service.planner.VisitRule.Preference;
import com.travelcanvas.backend.model.service.planner.VisitRule.Priority;
import com.travelcanvas.backend.model.service.planner.VisitRule.Stay;
import com.travelcanvas.backend.model.service.planner.VisitRule.TimeWindow;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import com.travelcanvas.backend.model.service.planner.VisitRule.WeatherRequirement;
import org.springframework.stereotype.Component;

@Component
public final class PlanScorer {
    public enum Violation {
        DAYS, UNKNOWN_CARD, DUPLICATE_CARD, NO_LOCATION, TRAVEL, ARRIVAL, DURATION,
        OPENING_HOURS, ACTIVITY_HOURS, RETURN_TRAVEL, MISSING_CARD,
        TIME_WINDOW, DAY_PIN, WEATHER, ORDER
    }

    public record Finding(Violation violation, LocalDate date, Long cardId) {
    }

    private record Gap(LocalDate date, long from, long to, int start, int end, int position) {
    }

    public record Evaluation(Score score, long travelMinutes, int visited, int excluded,
                             int correctReasons, List<Finding> findings) {
        public boolean feasible() {
            return findings.isEmpty();
        }
    }

    /** 원본 입력과 출력 타임라인만으로 이동·체류·복귀를 재검사한다. 솔버 점수와 설명은 읽지 않는다. */
    public Evaluation evaluate(Trip trip, Itinerary result) {
        return evaluate(PlanningInput.baseline(trip), result);
    }

    /** 초안 저장 전에는 시간·순서 위반과 누락·중복만 검사한다. */
    public boolean feasible(PlanningInput input, Itinerary result) {
        return inspect(input, result).findings().isEmpty();
    }

    /** 원본 이동시간과 방문 시각으로 점수를 재계산하고 제외 사유별 삽입 가능성을 검사한다. */
    public Evaluation evaluate(PlanningInput input, Itinerary result) {
        var review = inspect(input, result);
        var visited = review.timeline().visited().keySet();
        int correctReasons = 0;
        for (var card : input.trip().candidates()) {
            var reason = review.reasons().get(card.cardId());
            if (reason != null && reason == review.timeline().expectedReason(card,
                    review.byCard().getOrDefault(card.cardId(), List.of()))) {
                correctReasons++;
            }
        }
        var score = score(input.trip(), review);
        return new Evaluation(score, review.travel(), visited.size(), input.trip().candidates().size() - visited.size(),
                correctReasons, review.findings());
    }

    /** 제외 사유를 저장하지 않던 시기의 방문 시각과 빈 구간을 그대로 검사한다. */
    public List<Itinerary.Exclusion> expectedExclusions(PlanningInput input, List<Itinerary.Day> days) {
        var review = inspect(input, new Itinerary(days, List.of(), null));
        var exclusions = new ArrayList<Itinerary.Exclusion>();
        for (var card : input.trip().candidates()) {
            if (!review.timeline().visited().containsKey(card.cardId())) {
                var items = review.byCard().getOrDefault(card.cardId(), List.of());
                var reason = review.timeline().expectedReason(card, items);
                if (reason != null) {
                    exclusions.add(new Itinerary.Exclusion(card.cardId(), reason));
                }
            }
        }
        return List.copyOf(exclusions);
    }

    private record Review(Map<Long, Reason> reasons, Map<Long, List<VisitRule>> byCard, ExclusionCheck timeline,
                          long travel, long balance, List<Finding> findings) {
    }

    private Review inspect(PlanningInput input, Itinerary result) {
        var trip = input.trip();
        var weather = input.weather();
        var cards = new HashMap<Long, Candidate>();
        trip.candidates().forEach(card -> cards.put(card.cardId(), card));
        var byCard = input.rules().stream().collect(Collectors.groupingBy(VisitRule::cardId));
        var orders = input.rules().stream().filter(Order.class::isInstance).map(Order.class::cast).toList();
        var findings = new ArrayList<Finding>();
        var visited = new HashMap<Long, Integer>();
        var gaps = new ArrayList<Gap>();
        long travel = 0;
        long balance = 0;
        int usedDays = 0;
        if (result.days().size() != trip.dayCount()) {
            findings.add(new Finding(Violation.DAYS, null, null));
        }
        for (int i = 0; i < result.days().size(); i++) {
            var day = result.days().get(i);
            var date = day.date();
            if (!trip.startDate().plusDays(i).equals(date)) {
                findings.add(new Finding(Violation.DAYS, date, null));
            }
            long previous = trip.lodgingId();
            int available = trip.activity().startMinute();
            long active = 0;
            int visitedBefore = visited.size();
            for (var stop : day.stops()) {
                long id = stop.cardId();
                var card = cards.get(id);
                if (card == null || card.placeId() == null) {
                    findings.add(new Finding(card == null ? Violation.UNKNOWN_CARD : Violation.NO_LOCATION, date, id));
                    continue;
                }
                int position = visited.size();
                if (visited.putIfAbsent(id, position) != null) {
                    findings.add(new Finding(Violation.DUPLICATE_CARD, date, id));
                }
                int leg = trip.travel(previous, card.placeId());
                travel += leg;
                if (stop.travelMin() != leg) {
                    findings.add(new Finding(Violation.TRAVEL, date, id));
                }
                LocalTime arrival = stop.arriveAt();
                LocalTime departure = stop.departAt();
                active += leg + ChronoUnit.MINUTES.between(arrival, departure);
                gaps.add(new Gap(date, previous, card.placeId(), available, arrival.toSecondOfDay() / 60, position));
                if (arrival.toSecondOfDay() / 60 < available + leg
                        || !arrival.equals(arrival.truncatedTo(ChronoUnit.MINUTES))) {
                    findings.add(new Finding(Violation.ARRIVAL, date, id));
                }
                checkVisit(trip, card, stop, date, byCard.getOrDefault(id, List.of()), weather.get(date), findings);
                available = departure.toSecondOfDay() / 60;
                previous = card.placeId();
            }
            gaps.add(new Gap(date, previous, trip.lodgingId(), available, trip.activity().endMinute(), visited.size()));
            int back = trip.travel(previous, trip.lodgingId());
            travel += back;
            if (visited.size() > visitedBefore) {
                usedDays++;
                balance += DayBalance.loadPenalty(trip, active + back);
            }
            if (day.returnTravelMin() != back) {
                findings.add(new Finding(Violation.RETURN_TRAVEL, date, null));
            }
            if (available + back > trip.activity().endMinute()) {
                findings.add(new Finding(Violation.ACTIVITY_HOURS, date, null));
            }
        }

        for (var order : orders) {
            var before = visited.get(order.cardId());
            var after = visited.get(order.afterCardId());
            if (before != null && after != null && before >= after) {
                findings.add(new Finding(Violation.ORDER, null, order.cardId()));
            }
        }
        var reasons = new HashMap<Long, Reason>();
        for (var excluded : result.exclusions()) {
            long id = excluded.cardId();
            if (!cards.containsKey(id)) {
                findings.add(new Finding(Violation.UNKNOWN_CARD, null, id));
            } else if (visited.containsKey(id) || reasons.containsKey(id)) {
                findings.add(new Finding(Violation.DUPLICATE_CARD, null, id));
            } else {
                reasons.put(id, excluded.reasonCode());
            }
        }
        for (var card : trip.candidates()) {
            long id = card.cardId();
            if (visited.containsKey(id)) {
                continue;
            }
            if (!reasons.containsKey(id)) {
                findings.add(new Finding(Violation.MISSING_CARD, null, id));
            }
            if (card.placeId() != null && duration(card, byCard.getOrDefault(id, List.of())).isEmpty()) {
                findings.add(new Finding(Violation.DURATION, null, id));
            }
        }
        var timeline = new ExclusionCheck(trip, weather, orders, gaps, visited);
        balance += DayBalance.emptyPenalty(trip, visited.size(), usedDays);
        return new Review(reasons, byCard, timeline, travel, balance, List.copyOf(findings));
    }

    private void checkVisit(Trip trip, Candidate card, Stop stop, LocalDate date,
                            List<VisitRule> items, Weather weather, List<Finding> findings) {
        long id = card.cardId();
        var arrival = stop.arriveAt();
        var departure = stop.departAt();
        var stay = duration(card, items);
        if (stay.isEmpty() || !Duration.between(arrival, departure).equals(Duration.ofMinutes(stay.getAsInt()))) {
            findings.add(new Finding(Violation.DURATION, date, id));
        }
        for (var item : items) {
            if (item instanceof DayPin pin && !trip.startDate().plusDays(pin.day() - 1L).equals(date)) {
                findings.add(new Finding(Violation.DAY_PIN, date, id));
            } else if (item instanceof WeatherRequirement forecast && forecast.weather() != weather) {
                findings.add(new Finding(Violation.WEATHER, date, id));
            } else if (item instanceof TimeWindow limit && (arrival.isBefore(limit.window().start())
                    || departure.isAfter(limit.window().end()))) {
                findings.add(new Finding(Violation.TIME_WINDOW, date, id));
            }
        }
        if (card.hours().getOrDefault(date, List.of()).stream().noneMatch(window ->
                !arrival.isBefore(window.start()) && !departure.isAfter(window.end()))) {
            findings.add(new Finding(Violation.OPENING_HOURS, date, id));
        }
        if (arrival.isBefore(trip.activity().start()) || departure.isAfter(trip.activity().end())) {
            findings.add(new Finding(Violation.ACTIVITY_HOURS, date, id));
        }
    }

    private Score score(Trip trip, Review review) {
        var visited = review.timeline().visited().keySet();
        long missingRequired = 0;
        long skipped = 0;
        for (var card : trip.candidates()) {
            if (card.placeId() == null) {
                continue;
            }
            var items = review.byCard().getOrDefault(card.cardId(), List.of());
            boolean included = visited.contains(card.cardId());
            if (!included && has(items, Preference.MUST_VISIT)) {
                missingRequired++;
            }
            if (has(items, Preference.AVOID)) {
                skipped += included ? 1 : 0;
            } else if (!included) {
                skipped += has(items, Preference.NICE_TO_HAVE) ? 2 : 1;
            }
        }
        long cost = review.travel() + review.balance() + skipped * DayBalance.skipPenalty(trip);
        return new Score(-review.findings().size(), -missingRequired, -cost);
    }

    private static boolean has(List<VisitRule> items, Preference preference) {
        return items.stream().anyMatch(rule -> rule instanceof Priority priority
                && priority.preference() == preference);
    }

    /** 명시값이 서로 다르면 방문을 제외해도 해소되지 않는 충돌이다. 명시값이 없을 때만 기본값을 쓴다. */
    private static OptionalInt duration(Candidate card, List<VisitRule> items) {
        Integer minutes = null;
        for (var item : items) {
            if (item instanceof Stay stay) {
                if (minutes != null && minutes != stay.minutes()) {
                    return OptionalInt.empty();
                }
                minutes = stay.minutes();
            }
        }
        return OptionalInt.of(minutes == null ? card.duration() : minutes);
    }

    /** 제출된 시각을 고정한 채, 원본 행렬의 왕복·경유 이동과 순서를 지켜 추가 방문할 수 있는지 본다. */
    private record ExclusionCheck(Trip trip, Map<LocalDate, Weather> weather, List<Order> orders,
                                  List<Gap> gaps, Map<Long, Integer> visited) {
        Reason expectedReason(Candidate card, List<VisitRule> items) {
            if (card.placeId() == null) {
                return Reason.NO_LOCATION;
            }
            var duration = duration(card, items);
            if (duration.isEmpty()) {
                return null;
            }
            var dates = trip.startDate().datesUntil(trip.startDate().plusDays(trip.dayCount())).toList();
            if (dates.stream().allMatch(date -> card.hours().get(date).isEmpty())) {
                return Reason.CLOSED;
            }
            int stay = duration.getAsInt();
            var possible = dates.stream()
                    .filter(date -> fits(card, items, date, stay, 0, 1440)).toList();
            if (possible.isEmpty()) {
                return Reason.WINDOW_CONFLICT;
            }
            var matching = possible.stream().filter(date -> items.stream().allMatch(rule ->
                    !(rule instanceof WeatherRequirement forecast) || forecast.weather() == weather.get(date)))
                    .toList();
            if (matching.isEmpty()) {
                return possible.stream().allMatch(weather::containsKey)
                        ? Reason.WEATHER_MISMATCH : Reason.WEATHER_UNKNOWN;
            }
            if (has(items, Preference.AVOID) && !has(items, Preference.MUST_VISIT)) {
                return Reason.USER_AVOID;
            }
            boolean orderBlocked = false;
            for (var gap : gaps) {
                int earliest = Math.max(trip.activity().startMinute(), gap.start())
                        + trip.travel(gap.from(), card.placeId());
                int latest = Math.min(trip.activity().endMinute(), gap.end())
                        - trip.travel(card.placeId(), gap.to());
                if (matching.contains(gap.date()) && fits(card, items, gap.date(), stay, earliest, latest)) {
                    if (inOrder(card.cardId(), gap.position())) {
                        return null; // 넣을 수 있는 후보에는 올바른 제외 사유가 없다.
                    }
                    orderBlocked = true;
                }
            }
            return orderBlocked ? Reason.WINDOW_CONFLICT : Reason.NO_TIME;
        }

        private boolean fits(Candidate card, List<VisitRule> items, LocalDate date, int stay, int start, int end) {
            int first = Math.max(start, trip.activity().startMinute());
            int last = Math.min(end, trip.activity().endMinute());
            for (var item : items) {
                if (item instanceof DayPin pin && !trip.startDate().plusDays(pin.day() - 1L).equals(date)) {
                    return false;
                }
                if (item instanceof TimeWindow limit) {
                    first = Math.max(first, limit.window().startMinute());
                    last = Math.min(last, limit.window().endMinute());
                }
            }
            for (var window : card.hours().get(date)) {
                int available = Math.min(last, window.endMinute()) - Math.max(first, window.startMinute());
                if (available >= stay) {
                    return true;
                }
            }
            return false;
        }

        private boolean inOrder(long id, int position) {
            for (var edge : orders) {
                long target = edge.afterCardId();
                if (target == id && visited.containsKey(edge.cardId()) && visited.get(edge.cardId()) >= position) {
                    return false;
                }
                if (edge.cardId() == id && visited.containsKey(target) && visited.get(target) < position) {
                    return false;
                }
            }
            return true;
        }
    }
}
