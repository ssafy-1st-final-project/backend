package com.travelcanvas.backend.model.service.constraint;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;

import com.travelcanvas.backend.model.service.planner.VisitRule.Meal;

/** 시간대 표는 모델에 전달하고 서버는 응답의 24시간 시각 형식과 순서만 확인한다. */
final class TimeWindows {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm")
            .withResolverStyle(ResolverStyle.STRICT);

    private TimeWindows() {
    }

    static String promptTable(boolean legacy) {
        String standard = "오전 09:00~12:00, 오후 12:00~17:00, 저녁 " + hours(Meal.DINNER) + ", 밤 19:00~23:59";
        return legacy ? standard : "아침 " + hours(Meal.BREAKFAST) + ", 점심 " + hours(Meal.LUNCH) + ", " + standard;
    }

    private static String hours(Meal meal) {
        return meal.window().start() + "~" + meal.window().end();
    }

    static boolean valid(String start, String end) {
        try {
            return LocalTime.parse(start, CLOCK).isBefore(LocalTime.parse(end, CLOCK));
        } catch (DateTimeParseException invalid) {
            return false;
        }
    }
}
