package com.travelcanvas.backend.model.service.planner;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import com.travelcanvas.backend.exception.PlanConflictException;
import com.travelcanvas.backend.model.service.planner.VisitRules.Timing;

/** 방문 순서와 무관하게 명시한 시간대·체류시간만으로 불가능한 경우를 찾는다. */
final class VisitCapacity {
    private VisitCapacity() {
    }

    /** 전체 여행에서 먼저 확인한 뒤 같은 날로 고정된 방문끼리만 다시 검사한다. */
    static void verify(List<Timing> visits, int days) {
        check(visits, days, false);
        if (days > 1) {
            var pinned = visits.stream().filter(v -> v.pin() != null)
                    .collect(Collectors.groupingBy(v -> v.pin().day()));
            for (var sameDay : pinned.values()) {
                check(sameDay, 1, true);
            }
        }
    }

    private static void check(List<Timing> visits, int days, boolean pinned) {
        if (visits.size() < 2) {
            return;
        }
        // 각 종료 시각까지 방문을 끝내야 하는 후보를 시작 분별로 누적한다.
        var ordered = visits.stream().sorted(Comparator.comparingInt(Timing::end)).toList();
        var minutes = new int[1440];
        for (int i = 0; i < ordered.size(); i++) {
            var current = ordered.get(i);
            minutes[current.start()] += current.stay().minutes();
            int end = current.end();
            if (i + 1 < ordered.size() && ordered.get(i + 1).end() == end) {
                continue;
            }
            int total = 0;
            for (int start = end - 1; start >= 0; start--) {
                // 이 구간 안에서만 방문할 수 있는 후보의 체류시간을 합산한다.
                total += minutes[start];
                int available = (end - start) * days;
                if (total > available) {
                    throw overloaded(visits, start, end, available, pinned);
                }
            }
        }
        if (days == 1) {
            // 총량은 맞아도 긴 체류를 중간에 나눌 수 없으므로 두 순서를 모두 확인한다.
            for (int i = 0; i < visits.size(); i++) {
                var a = visits.get(i);
                for (int j = 0; j < i; j++) {
                    var b = visits.get(j);
                    if (!canPrecede(a, b) && !canPrecede(b, a)) {
                        throw conflict(List.of(a, b), pinned);
                    }
                }
            }
        }
    }

    private static boolean canPrecede(Timing first, Timing second) {
        return first.start() + first.stay().minutes() <= second.end() - second.stay().minutes();
    }

    /** 체류시간이 긴 순으로 담아 한 건이라도 빼면 구간 안에 들어가는 조건만 보고한다. */
    private static PlanConflictException overloaded(List<Timing> visits, int start, int end, int available,
                                                     boolean pinned) {
        var involved = visits.stream().filter(v -> v.start() >= start && v.end() <= end)
                .sorted(Comparator.comparingInt((Timing v) -> v.stay().minutes()).reversed()).toList();
        int count = 0;
        while (available >= 0) {
            available -= involved.get(count++).stay().minutes();
        }
        return conflict(involved.subList(0, count), pinned);
    }

    private static PlanConflictException conflict(List<Timing> visits, boolean pinned) {
        var ids = new ArrayList<Long>();
        for (var visit : visits) {
            ids.add(visit.stay().constraintId());
            if (pinned) {
                ids.add(visit.pin().constraintId());
            }
            if (visit.lower() != null) {
                ids.add(visit.lower().constraintId());
            }
            if (visit.upper() != null) {
                ids.add(visit.upper().constraintId());
            }
        }
        return new PlanConflictException(ids);
    }
}
