package com.travelcanvas.backend.model.service.planner;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.travelcanvas.backend.exception.RoutingUnavailableException;
import com.travelcanvas.backend.model.service.constraint.CategoryRules;

/** A0 입력에는 이름·설명과 해석 결과를 받지 않는다. 이동시간은 장소 ID 간 방향별 분 단위다. */
public record Trip(LocalDate startDate, int dayCount, Window activity, long lodgingId,
                   List<Candidate> candidates, Map<Long, Map<Long, Integer>> travelMinutes) {
    public Trip {
        Objects.requireNonNull(startDate);
        Objects.requireNonNull(activity);
        if (dayCount < 1) {
            throw new IllegalArgumentException("여행 기간은 하루 이상이어야 합니다.");
        }
        candidates = List.copyOf(candidates);
        var ids = new HashSet<Long>();
        var places = new HashSet<Long>();
        places.add(lodgingId);
        for (var card : candidates) {
            if (!ids.add(card.cardId())) {
                throw new IllegalArgumentException("후보 카드 ID가 중복되었습니다.");
            }
            if (card.placeId() != null) {
                places.add(card.placeId());
                for (int day = 0; day < dayCount; day++) {
                    if (!card.hours().containsKey(startDate.plusDays(day))) {
                        throw new IllegalArgumentException("날짜별 운영시간이 필요합니다. 휴무는 빈 목록으로 지정하세요.");
                    }
                }
            }
        }
        var matrix = new HashMap<Long, Map<Long, Integer>>();
        for (long from : places) {
            var row = Map.copyOf(travelMinutes.getOrDefault(from, Map.of()));
            for (long to : places) {
                if (from != to && (row.getOrDefault(to, -1) < 0 || row.get(to) > 1440)) {
                    throw new RoutingUnavailableException();
                }
            }
            matrix.put(from, row);
        }
        travelMinutes = Map.copyOf(matrix);
    }

    public int travel(long from, long to) {
        return from == to ? 0 : travelMinutes.get(from).get(to);
    }

    public record Candidate(long cardId, String category, Long placeId, Map<LocalDate, List<Window>> hours) {
        public Candidate {
            CategoryRules.stayMinutes(category);
            hours = hours.entrySet().stream().collect(Collectors.toUnmodifiableMap(
                    Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
        }

        public int duration() {
            return CategoryRules.stayMinutes(category);
        }
    }

    /** 초 단위 활동시간을 분 단위로 좁히면 시작과 종료가 같은 빈 구간이 될 수 있다. */
    public record Window(LocalTime start, LocalTime end) {
        public Window {
            if (start.isAfter(end) || start.getSecond() != 0 || end.getSecond() != 0
                    || start.getNano() != 0 || end.getNano() != 0) {
                throw new IllegalArgumentException("같은 날의 분 단위 시작·종료 시각을 지정하세요.");
            }
        }

        public int startMinute() {
            return start.toSecondOfDay() / 60;
        }

        public int endMinute() {
            return end.toSecondOfDay() / 60;
        }
    }
}
