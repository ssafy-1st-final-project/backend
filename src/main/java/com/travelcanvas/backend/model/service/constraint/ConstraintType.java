package com.travelcanvas.backend.model.service.constraint;

import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** 조건 유형별 매개변수 구조와 허용 범위. */
enum ConstraintType {
    MUST_VISIT(Map::isEmpty),
    NICE_TO_HAVE(Map::isEmpty),
    AVOID(Map::isEmpty),
    TIME_WINDOW(p -> p.size() == 2 && p.get("start") instanceof String && p.get("end") instanceof String) {
        @Override
        boolean inRange(Map<String, Object> params, int tripDays) {
            return TimeWindows.valid((String) params.get("start"), (String) params.get("end"));
        }
    },
    DAY_PIN(integer("day")) {
        @Override
        boolean inRange(Map<String, Object> params, int tripDays) {
            return number(params, "day") >= 1 && number(params, "day") <= tripDays;
        }
    },
    WEATHER(choice("weather", Set.of("RAIN", "CLEAR"))),
    DURATION(integer("minutes")) {
        @Override
        boolean inRange(Map<String, Object> params, int tripDays) {
            return number(params, "minutes") >= 1 && number(params, "minutes") <= 1440;
        }
    },
    ORDER(integer("afterCardId")) {
        @Override
        boolean inRange(Map<String, Object> params, int tripDays) {
            return number(params, "afterCardId") > 0;
        }
    },
    UNSUPPORTED(Map::isEmpty);

    private final Predicate<Map<String, Object>> shape;

    ConstraintType(Predicate<Map<String, Object>> shape) {
        this.shape = shape;
    }

    boolean hasShape(Map<String, Object> params) {
        return shape.test(params);
    }

    boolean editableParams() {
        return this == TIME_WINDOW || this == DAY_PIN || this == DURATION;
    }

    /** 열거값과 빈 매개변수는 스키마 검사가 허용 범위 검사까지 포함한다. */
    boolean inRange(Map<String, Object> params, int tripDays) {
        return hasShape(params);
    }

    private static Predicate<Map<String, Object>> integer(String key) {
        return p -> p.size() == 1 && (p.get(key) instanceof Integer || p.get(key) instanceof Long);
    }

    private static Predicate<Map<String, Object>> choice(String key, Set<String> allowed) {
        return p -> p.size() == 1 && p.get(key) instanceof String value && allowed.contains(value);
    }

    static long number(Map<String, Object> params, String key) {
        return ((Number) params.get(key)).longValue();
    }
}
