package com.travelcanvas.backend.model.service.constraint;

import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;

/** 날짜와 체류시간은 원문에서 단위까지 읽고 인용 범위를 확인한다. */
final class NumericEvidence {
    private static final Pattern DAY = Pattern.compile("(?<!\\d)(\\d{1,3})일\\s*차|(?:첫|둘째|마지막)\\s*날");
    private static final Pattern DURATION = Pattern.compile(
            "(?<!\\d)(?:(\\d{1,2})시간(?:\\s*(\\d{1,2})분)?|(\\d{1,4})분)");

    private NumericEvidence() {
    }

    static void addDayAndDuration(Input card, List<Condition> result) {
        var day = DAY.matcher(card.nameDesc());
        while (day.find()) {
            result.add(new Condition("DAY_PIN", card.cardId(), Map.of("day", dayNumber(day)), day.group()));
        }
        var duration = DURATION.matcher(card.nameDesc());
        if (duration.find()) {
            var params = Map.<String, Object>of("minutes", minutes(duration));
            result.add(new Condition("DURATION", card.cardId(), params, duration.group()));
        }
    }

    static boolean supportsDay(String text, String span, long day, boolean userEdit) {
        // 날짜를 직접 수정한 경우에는 원래 날짜 표현이 온전히 남았는지만 검사한다.
        return !DAY.matcher(span).find() || DAY.matcher(text).results()
                .anyMatch(m -> ConstraintEvidence.covers(text, span, m.start(), m.end())
                        && (userEdit || dayNumber(m) == day));
    }

    static boolean sameDay(String text, String left, String right) {
        if (!DAY.matcher(left).find() && !DAY.matcher(right).find()) {
            return left.contains(right) || right.contains(left);
        }
        return DAY.matcher(text).results().anyMatch(m -> ConstraintEvidence.covers(text, left, m.start(), m.end())
                && ConstraintEvidence.covers(text, right, m.start(), m.end()));
    }

    static boolean supportsDuration(String text, String span, long minutes) {
        // '1시간 30분'의 일부인 '30분'은 별도의 체류시간이 아니다.
        return !DURATION.matcher(span).find() || DURATION.matcher(text).results()
                .anyMatch(m -> ConstraintEvidence.covers(text, span, m.start(), m.end()) && minutes(m) == minutes);
    }

    private static int dayNumber(MatchResult match) {
        if (match.group(1) != null) {
            return Integer.parseInt(match.group(1));
        }
        if (match.group().startsWith("마지막")) {
            return -1;
        }
        return match.group().startsWith("첫") ? 1 : 2;
    }

    private static int minutes(MatchResult match) {
        if (match.group(1) == null) {
            return Integer.parseInt(match.group(3));
        }
        int hours = Integer.parseInt(match.group(1));
        return hours * 60 + (match.group(2) == null ? 0 : Integer.parseInt(match.group(2)));
    }
}
