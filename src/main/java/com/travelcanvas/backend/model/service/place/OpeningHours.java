package com.travelcanvas.backend.model.service.place;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.travelcanvas.backend.model.service.planner.Trip.Window;
import tools.jackson.databind.JsonNode;

/** 장소의 요일별 운영시간을 일정 계산기의 방문 가능 구간으로 변환한다. */
public record OpeningHours(List<Window> windows, boolean unverified) {
    static final Window DEFAULT_WINDOW = new Window(LocalTime.of(9, 0), LocalTime.of(18, 0));

    /** 날짜별 예외를 우선 적용하며, 확인된 휴무에는 기본값을 적용하지 않는다. */
    public static OpeningHours on(JsonNode schedule, LocalDate date) {
        var key = schedule != null && schedule.has(date.toString())
                ? date.toString() : date.getDayOfWeek().name();
        var windows = schedule == null ? null : readWindows(schedule.path(key));
        return windows == null ? new OpeningHours(List.of(DEFAULT_WINDOW), true) : new OpeningHours(windows, false);
    }

    static boolean hasVerifiedWeek(JsonNode schedule) {
        return schedule != null && Arrays.stream(DayOfWeek.values())
                .allMatch(day -> readWindows(schedule.path(day.name())) != null);
    }

    /** 빈 배열은 휴무, 값이 없거나 해석할 수 없는 경우는 미확인이다. */
    private static List<Window> readWindows(JsonNode node) {
        if (!node.isArray()) {
            return null;
        }
        var windows = new ArrayList<Window>();
        var previousEnd = LocalTime.MIN;
        try {
            for (var value : node) {
                var window = new Window(LocalTime.parse(value.path("start").asText("")),
                        LocalTime.parse(value.path("end").asText("")));
                if (window.start().isBefore(previousEnd)) {
                    return null;
                }
                windows.add(window);
                previousEnd = window.end();
            }
        } catch (DateTimeParseException | IllegalArgumentException ex) {
            return null;
        }
        return List.copyOf(windows);
    }
}
