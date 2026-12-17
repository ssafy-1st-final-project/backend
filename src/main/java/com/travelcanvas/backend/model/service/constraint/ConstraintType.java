package com.travelcanvas.backend.model.service.constraint;

import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import com.travelcanvas.backend.model.service.constraint.ConstraintEvidence.Preference;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;

/** 유형별 스키마, 허용 범위, 원문 검증과 재해석 시 같은 조건을 식별하는 기준. */
enum ConstraintType {
    MUST_VISIT(Preference.MUST_VISIT),
    NICE_TO_HAVE(Preference.NICE_TO_HAVE),
    AVOID(Preference.AVOID),
    TIME_WINDOW(p -> p.size() == 2 && p.get("start") instanceof String && p.get("end") instanceof String) {
        @Override
        boolean inRange(Map<String, Object> params, int tripDays) {
            return TimeWindows.valid((String) params.get("start"), (String) params.get("end"));
        }

        @Override
        boolean sameProposal(Condition edit, Condition proposal, Input card) {
            // PATCH 이후의 시각은 원문과 다를 수 있으므로 인용한 구절의 원래 시간대를 비교한다.
            return TimeExpression.find(card).stream().anyMatch(expression -> expression.quotedBy(card, edit)
                    && expression.value().params().equals(proposal.params()));
        }
    },
    DAY_PIN(integer("day")) {
        @Override
        boolean inRange(Map<String, Object> params, int tripDays) {
            return number(params, "day") >= 1 && number(params, "day") <= tripDays;
        }

        @Override
        boolean sameProposal(Condition edit, Condition proposal, Input card) {
            return NumericEvidence.sameDay(card.nameDesc(), edit.sourceSpan(), proposal.sourceSpan());
        }
    },
    WEATHER(choice("weather", Set.of("RAIN", "CLEAR"))),
    DURATION(integer("minutes")) {
        @Override
        boolean inRange(Map<String, Object> params, int tripDays) {
            return number(params, "minutes") >= 1 && number(params, "minutes") <= 1440;
        }

        @Override
        boolean sameProposal(Condition edit, Condition proposal, Input card) {
            // 규칙 모드의 기본값은 기존에 편집한 명시적 체류시간을 대체하지 않는다.
            return proposal.sourceSpan() == null
                    || number(edit.params(), "minutes") == number(proposal.params(), "minutes");
        }
    },
    ORDER(integer("afterCardId")) {
        @Override
        boolean inRange(Map<String, Object> params, int tripDays) {
            return number(params, "afterCardId") > 0;
        }

        @Override
        boolean sameProposal(Condition edit, Condition proposal, Input card) {
            return number(edit.params(), "afterCardId") == number(proposal.params(), "afterCardId");
        }
    },
    MEAL_SLOT(choice("slot", Set.of("BREAKFAST", "LUNCH", "DINNER"))),
    UNSUPPORTED(Map::isEmpty);

    private final Predicate<Map<String, Object>> shape;
    private final Preference preference;

    ConstraintType(Predicate<Map<String, Object>> shape) {
        this.shape = shape;
        this.preference = null;
    }

    ConstraintType(Preference preference) {
        this.shape = Map::isEmpty;
        this.preference = preference;
    }

    boolean hasShape(Map<String, Object> params) {
        return shape.test(params);
    }

    boolean editableParams() {
        return this == TIME_WINDOW || this == DAY_PIN;
    }

    /** 열거값과 빈 매개변수는 스키마 검사가 허용 범위 검사까지 포함한다. */
    boolean inRange(Map<String, Object> params, int tripDays) {
        return hasShape(params);
    }

    Condition resolve(Condition item, Map<Long, Input> cards, boolean userEdit) {
        var card = cards.get(item.cardId());
        return switch (this) {
            case DAY_PIN, TIME_WINDOW, MEAL_SLOT, DURATION ->
                    TimeExpression.resolve(card, cards.values(), item, userEdit);
            case WEATHER -> ConstraintEvidence.matchesWeather(card, item, cards.values()) ? item : null;
            case MUST_VISIT, NICE_TO_HAVE, AVOID ->
                    preference.find(card, item.sourceSpan(), cards.values()) != null ? item : null;
            case ORDER -> {
                var target = cards.get(number(item.params(), "afterCardId"));
                var span = ConstraintEvidence.orderSpan(card, target, cards.values(), item.sourceSpan());
                yield span == null ? null : item;
            }
            case UNSUPPORTED -> item;
        };
    }

    boolean sameProposal(Condition edit, Condition proposal, Input card) {
        return edit.params().equals(proposal.params());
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
