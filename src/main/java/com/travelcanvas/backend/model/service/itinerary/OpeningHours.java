package com.travelcanvas.backend.model.service.itinerary;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.planner.Trip.Window;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

record OpeningHours(Map<LocalDate, List<Window>> hours, boolean unverified) {
    private static final List<Window> DEFAULT = List.of(new Window(LocalTime.of(9, 0), LocalTime.of(18, 0)));

    /** 특정 날짜가 요일보다 우선한다. 빈 배열(휴무)과 정보 누락을 구분한다. */
    static OpeningHours read(JsonMapper json, String source, LocalDate start, int count) {
        var root = source == null ? json.createObjectNode() : json.readTree(source);
        var days = new HashMap<LocalDate, List<Window>>();
        boolean unknown = false;
        for (int i = 0; i < count; i++) {
            var date = start.plusDays(i);
            var key = root.has(date.toString()) ? date.toString() : date.getDayOfWeek().name();
            var windows = intervals(root.path(key));
            unknown |= windows == null;
            days.put(date, windows == null ? DEFAULT : windows);
        }
        return new OpeningHours(Map.copyOf(days), unknown);
    }

    /** null은 기본값을 써야 하는 날, 빈 목록은 확인된 휴무다. */
    private static List<Window> intervals(JsonNode node) {
        if (!node.isArray()) {
            return null;
        }
        var windows = new ArrayList<Window>();
        try {
            for (var interval : node) {
                var window = new Window(LocalTime.parse(interval.path("start").asString("")),
                        LocalTime.parse(interval.path("end").asString("")));
                if (window.start().equals(window.end())) {
                    return null;
                }
                windows.add(window);
            }
        } catch (DateTimeParseException | IllegalArgumentException malformed) {
            return null;
        }
        windows.sort(Comparator.comparing(Window::start));
        return List.copyOf(windows);
    }
}
