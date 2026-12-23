package com.travelcanvas.backend.model.service.benchmark.plan;

import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.planner.Itinerary.Exclusion;
import com.travelcanvas.backend.model.service.planner.Itinerary.Reason;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.Trip.Candidate;
import com.travelcanvas.backend.model.service.planner.Trip.Window;
import com.travelcanvas.backend.model.service.planner.VisitRule.DayPin;
import com.travelcanvas.backend.model.service.planner.VisitRule.Order;
import com.travelcanvas.backend.model.service.planner.VisitRule.Stay;
import com.travelcanvas.backend.model.service.planner.VisitRule.TimeWindow;

final class ExclusionExplanation {
    private ExclusionExplanation() {
    }

    /** 정답과 무관하게 솔버가 받은 조건과 실제 제외 코드로 설명한다. */
    static String explain(PlanningInput input, Exclusion exclusion) {
        var reason = exclusion.reasonCode();
        if (reason == Reason.NO_LOCATION) {
            return "위치가 지정되지 않아 이동시간을 계산할 수 없습니다.";
        }
        if (reason != Reason.WINDOW_CONFLICT && reason != Reason.NO_TIME) {
            return reason.text();
        }
        var trip = input.trip();
        long id = exclusion.cardId();
        var card = trip.candidates().stream().filter(c -> c.cardId() == id).findFirst().orElse(null);
        if (card == null || card.placeId() == null) {
            return reason.text();
        }
        int stay = card.duration();
        int day = 0;
        var requested = new Interval(0, 1440);
        boolean ordered = false;
        for (var rule : input.rules()) {
            if (rule instanceof Order order && (order.cardId() == id || order.afterCardId() == id)) {
                ordered = true;
            }
            if (rule.cardId() != id) {
                continue;
            }
            if (rule instanceof Stay duration) {
                stay = duration.minutes();
            } else if (rule instanceof DayPin pin) {
                day = pin.day();
            } else if (rule instanceof TimeWindow limit) {
                requested = requested.intersect(limit.window());
            }
        }
        if (reason == Reason.NO_TIME) {
            return travelTime(trip, card, stay, requested.end());
        }
        var dates = trip.startDate().datesUntil(trip.startDate().plusDays(trip.dayCount()));
        var hours = day == 0 ? dates.flatMap(date -> card.hours().get(date).stream()).distinct().toList()
                : card.hours().getOrDefault(trip.startDate().plusDays(day - 1L), List.of());
        if (hours.isEmpty()) {
            return day == 0 ? reason.text() : "지정한 %d일차에는 영업하지 않습니다.".formatted(day);
        }
        return windowConflict(trip.activity(), hours, requested, stay, ordered);
    }

    /** 여러 날이나 점심 휴무 전후의 구간을 합치지 않고 한 번에 머물 수 있는 최장 구간을 찾는다. */
    private static String windowConflict(Window activity, List<Window> hours, Interval requested,
                                         int stay, boolean ordered) {
        var active = requested.intersect(activity);
        var longest = hours.stream().map(active::intersect).max(Comparator.comparingInt(Interval::minutes))
                .orElseThrow();
        if (longest.minutes() >= stay) {
            // 시간상 들어가는 후보도 기존 방문 순서에 어긋나면 같은 코드로 제외된다.
            return ordered ? "현재 일정에 추가하면 지정한 방문 순서를 지킬 수 없습니다." : Reason.WINDOW_CONFLICT.text();
        }
        if (longest.minutes() > 0) {
            return "방문 가능 시간은 최대 %s(%d분)입니다. 체류에 %d분이 필요합니다."
                    .formatted(longest.label(), longest.minutes(), stay);
        }
        if (requested.minutes() > 0 && requested.minutes() < 1440
                && hours.stream().noneMatch(window -> requested.intersect(window).minutes() > 0)) {
            String opening = hours.stream().map(w -> w.start() + "–" + w.end()).collect(Collectors.joining(", "));
            return "요청한 시간대(%s)와 영업시간(%s)이 겹치지 않습니다.".formatted(requested.label(), opening);
        }
        return Reason.WINDOW_CONFLICT.text();
    }

    /** 다른 방문에 따라 달라지는 시간 부족은 단독 왕복으로도 확인되는 경우에만 수치로 설명한다. */
    private static String travelTime(Trip trip, Candidate card, int stay, int deadline) {
        var activity = trip.activity();
        int outbound = trip.travel(trip.lodgingId(), card.placeId());
        int finish = activity.startMinute() + outbound + stay;
        if (finish > deadline && finish < 1440) {
            return "숙소에서 %s에 출발해 이동 %d분과 체류 %d분을 마치면 %s입니다. 방문 마감은 %s입니다."
                    .formatted(activity.start(), outbound, stay, clock(finish), clock(deadline));
        }
        int travel = outbound + trip.travel(card.placeId(), trip.lodgingId());
        int available = activity.endMinute() - activity.startMinute();
        if (travel + stay > available) {
            return "숙소 왕복 %d분과 체류 %d분을 합치면 하루 활동시간 %d분을 넘깁니다."
                    .formatted(travel, stay, available);
        }
        return Reason.NO_TIME.text();
    }

    private static LocalTime clock(int minute) {
        return LocalTime.ofSecondOfDay(minute * 60L);
    }

    private record Interval(int start, int end) {
        Interval intersect(Window window) {
            return new Interval(Math.max(start, window.startMinute()), Math.min(end, window.endMinute()));
        }

        int minutes() {
            return end - start;
        }

        String label() {
            return clock(start) + "–" + clock(end);
        }
    }
}
