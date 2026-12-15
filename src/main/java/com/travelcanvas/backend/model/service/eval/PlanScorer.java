package com.travelcanvas.backend.model.service.eval;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.Itinerary.Reason;
import com.travelcanvas.backend.model.service.planner.Itinerary.Score;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;

public final class PlanScorer {
    public enum Violation {
        DAYS, UNKNOWN_CARD, DUPLICATE_CARD, NO_LOCATION, TRAVEL, ARRIVAL, DURATION,
        OPENING_HOURS, ACTIVITY_HOURS, RETURN_TRAVEL, MISSING_CARD
    }

    public record Finding(Violation violation, LocalDate date, Long cardId) {
    }

    private record Gap(LocalDate date, long from, long to, int start, int end) {
    }

    public record Evaluation(Score score, long travelMinutes, int visited, int excluded,
                             int correctReasons, List<Finding> findings) {
        public boolean feasible() {
            return findings.isEmpty();
        }
    }

    /** 원본 입력과 출력 타임라인만으로 이동·체류·복귀를 재검사한다. 솔버 점수와 설명은 읽지 않는다. */
    public Evaluation evaluate(Trip trip, Itinerary result) {
        var cards = new HashMap<Long, Candidate>();
        trip.candidates().forEach(card -> cards.put(card.cardId(), card));
        var findings = new ArrayList<Finding>();
        var visited = new HashSet<Long>();
        var gaps = new ArrayList<Gap>();
        long travel = 0;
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
            for (var stop : day.stops()) {
                long id = stop.cardId();
                var card = cards.get(id);
                if (card == null || card.placeId() == null) {
                    findings.add(new Finding(card == null ? Violation.UNKNOWN_CARD : Violation.NO_LOCATION, date, id));
                    continue;
                }
                if (!visited.add(id)) {
                    findings.add(new Finding(Violation.DUPLICATE_CARD, date, id));
                }
                int leg = trip.travel(previous, card.placeId());
                travel += leg;
                if (stop.travelMin() != leg) {
                    findings.add(new Finding(Violation.TRAVEL, date, id));
                }
                LocalTime arrival = stop.arriveAt();
                LocalTime departure = stop.departAt();
                gaps.add(new Gap(date, previous, card.placeId(), available, arrival.toSecondOfDay() / 60));
                if (arrival.toSecondOfDay() / 60 < available + leg
                        || !arrival.equals(arrival.truncatedTo(ChronoUnit.MINUTES))) {
                    findings.add(new Finding(Violation.ARRIVAL, date, id));
                }
                if (!Duration.between(arrival, departure).equals(Duration.ofMinutes(card.duration()))) {
                    findings.add(new Finding(Violation.DURATION, date, id));
                }
                if (card.hours().getOrDefault(date, List.of()).stream().noneMatch(window ->
                        !arrival.isBefore(window.start()) && !departure.isAfter(window.end()))) {
                    findings.add(new Finding(Violation.OPENING_HOURS, date, id));
                }
                if (arrival.isBefore(trip.activity().start()) || departure.isAfter(trip.activity().end())) {
                    findings.add(new Finding(Violation.ACTIVITY_HOURS, date, id));
                }
                available = departure.toSecondOfDay() / 60;
                previous = card.placeId();
            }
            gaps.add(new Gap(date, previous, trip.lodgingId(), available, trip.activity().endMinute()));
            int back = trip.travel(previous, trip.lodgingId());
            travel += back;
            if (day.returnTravelMin() != back) {
                findings.add(new Finding(Violation.RETURN_TRAVEL, date, null));
            }
            if (available + back > trip.activity().endMinute()) {
                findings.add(new Finding(Violation.ACTIVITY_HOURS, date, null));
            }
        }

        Set<Long> reported = new HashSet<>(visited);
        int correctReasons = 0;
        for (var excluded : result.exclusions()) {
            long id = excluded.cardId();
            if (!cards.containsKey(id)) {
                findings.add(new Finding(Violation.UNKNOWN_CARD, null, id));
            } else if (!reported.add(id)) {
                findings.add(new Finding(Violation.DUPLICATE_CARD, null, id));
            } else if (excluded.reasonCode() == expectedReason(trip, cards.get(id))
                    && (excluded.reasonCode() != Reason.NO_TIME || !canInsert(trip, cards.get(id), gaps))) {
                correctReasons++;
            }
        }
        for (var card : trip.candidates()) {
            if (!reported.contains(card.cardId())) {
                findings.add(new Finding(Violation.MISSING_CARD, null, card.cardId()));
            }
        }
        long located = trip.candidates().stream().filter(card -> card.placeId() != null).count();
        long minutes = ChronoUnit.MINUTES.between(trip.activity().start(), trip.activity().end());
        long penalty = minutes * trip.dayCount() + 1;
        var score = new Score(-findings.size(), 0, -travel - (located - visited.size()) * penalty);
        return new Evaluation(score, travel, visited.size(), cards.size() - visited.size(),
                correctReasons, List.copyOf(findings));
    }

    /** 제출된 방문 시각을 고정하고, 원본 행렬의 왕복 또는 경유 시간을 빼고도 체류가 가능한지 검사한다. */
    private boolean canInsert(Trip trip, Candidate card, List<Gap> gaps) {
        for (var gap : gaps) {
            // 잘못 제출된 방문 시각이 이동에 쓸 수 있는 하루 활동시간까지 늘리지 않도록 한다.
            int gapStart = Math.max(gap.start(), trip.activity().startMinute());
            int gapEnd = Math.min(gap.end(), trip.activity().endMinute());
            int earliest = gapStart + trip.travel(gap.from(), card.placeId());
            int latest = gapEnd - trip.travel(card.placeId(), gap.to());
            for (var window : card.hours().getOrDefault(gap.date(), List.of())) {
                int start = Math.max(earliest, window.startMinute());
                int end = Math.min(latest, window.endMinute());
                if (end - start >= card.duration()) {
                    return true;
                }
            }
        }
        return false;
    }

    private Reason expectedReason(Trip trip, Candidate card) {
        if (card.placeId() == null) {
            return Reason.NO_LOCATION;
        }
        var windows = trip.startDate().datesUntil(trip.startDate().plusDays(trip.dayCount()))
                .flatMap(date -> card.hours().get(date).stream()).toList();
        if (windows.isEmpty()) {
            return Reason.CLOSED;
        }
        for (var window : windows) {
            LocalTime start = window.start().isAfter(trip.activity().start())
                    ? window.start() : trip.activity().start();
            LocalTime end = window.end().isBefore(trip.activity().end()) ? window.end() : trip.activity().end();
            if (ChronoUnit.MINUTES.between(start, end) >= card.duration()) {
                return Reason.NO_TIME;
            }
        }
        return Reason.WINDOW_CONFLICT;
    }
}
