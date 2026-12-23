package com.travelcanvas.backend.model.service.constraint;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import com.travelcanvas.backend.model.service.planner.VisitRule.Meal;

/** 시스템 메시지와 원문 검증에서 같은 시간대 표를 쓴다. */
final class TimeWindows {
    private static final Pattern CLOCK = Pattern.compile("(?:[01]\\d|2[0-3]):[0-5]\\d");
    private static final Pattern POINT = Pattern.compile(
            "(?<!\\d)(?<!\\d:)(?:(?<period>오전|오후|저녁|밤)에?\\s*)?(?<hour>\\d{1,2})"
                    + "(?::(?<digital>\\d{2})(?!\\d)|\\s*시(?!간)(?:\\s*(?:(?<minute>\\d{1,2})\\s*분|(?<half>반)))?)");
    private static final Pattern RANGE_SEPARATOR = Pattern.compile("\\s*(?:[~–-]|부터)\\s*");
    private static final List<Period> MEAL_PERIODS = List.of(
            new Period("아침", Meal.BREAKFAST), new Period("점심", Meal.LUNCH));
    private static final List<Period> PERIODS = List.of(
            new Period("오전", Pattern.compile("오전(?:에|\\s*일찍)?"), "09:00", "12:00"),
            new Period("오후", Pattern.compile("오후에?"), "12:00", "17:00"),
            new Period("저녁", Pattern.compile("저녁에?"), Meal.DINNER),
            new Period("밤", Pattern.compile("(?<![가-힣])밤(?=에|쯤|늦게|부터|까지|[^가-힣]|$)에?"), "19:00", "23:59"));

    private record Period(String label, Pattern cue, String start, String end) {
        Period(String label, Pattern cue, Meal meal) {
            this(label, cue, meal.window().start().toString(), meal.window().end().toString());
        }

        Period(String label, Meal meal) {
            this(label, null, meal);
        }

        String description() {
            return label + " " + start + "~" + end;
        }
    }

    private TimeWindows() {
    }

    static String promptTable(boolean legacy) {
        var standard = PERIODS.stream().map(Period::description).collect(Collectors.joining(", "));
        if (legacy) {
            return standard;
        }
        return MEAL_PERIODS.stream().map(Period::description).collect(Collectors.joining(", ")) + ", " + standard;
    }

    static boolean valid(String start, String end) {
        return CLOCK.matcher(start).matches() && CLOCK.matcher(end).matches() && start.compareTo(end) < 0;
    }

    /** '2시 30분'에서 시각의 분을 독립된 체류시간으로 중복 집계하지 않는다. */
    static boolean isClockMinute(String text, int start) {
        var point = POINT.matcher(text);
        while (point.find() && point.start() < start) {
            if (point.start("minute") == start) {
                return true;
            }
        }
        return false;
    }

    /** 명시된 시각 구간의 일부를 넓은 시간대의 근거로 인정하지 않는다. */
    static void collect(Input card, List<TimeExpression> result) {
        String text = card.nameDesc();
        addIntervals(card, result);
        // 모델이 시간대로 제시한 아침·점심은 표에 적힌 이름과 시각이 인용에 일치하는지 검증한다.
        for (var period : MEAL_PERIODS) {
            String label = period.label();
            for (int at = text.indexOf(label); at >= 0; at = text.indexOf(label, at + label.length())) {
                addPeriod(card, result, period, at, at + label.length());
            }
        }
        for (var period : PERIODS) {
            var cue = period.cue().matcher(text);
            while (cue.find()) {
                addPeriod(card, result, period, cue.start(), cue.end());
            }
        }
    }

    private static void addPeriod(Input card, List<TimeExpression> result, Period period, int start, int end) {
        String text = card.nameDesc();
        if (!POINT.matcher(text.substring(end).stripLeading()).lookingAt()) {
            var value = window(card, text.substring(start, end), period.start(), period.end());
            result.add(new TimeExpression(start, start + period.label().length(), value));
        }
    }

    /** 원문에서 양끝을 먼저 읽어 '오후'나 분을 잘라 인용해도 시각이 달라지지 않게 한다. */
    private static void addIntervals(Input card, List<TimeExpression> result) {
        String text = card.nameDesc();
        var first = POINT.matcher(text);
        while (first.find()) {
            var separator = RANGE_SEPARATOR.matcher(text).region(first.end(), text.length());
            if (!separator.lookingAt()) {
                continue;
            }
            var last = POINT.matcher(text).region(separator.end(), text.length());
            if (!last.lookingAt()) {
                continue;
            }
            String start = clock(first, null);
            String end = clock(last, first.group("period"));
            if (start == null || end == null || !valid(start, end)) {
                continue;
            }
            // 이미 24시간 표기인 '오전 10:00~11:00'은 시각만 인용해도 충분하다.
            boolean digital = text.startsWith(start, first.start("hour")) && text.startsWith(end, last.start("hour"));
            int from = digital ? first.start("hour") : first.start();
            int to = text.startsWith("까지", last.end()) ? last.end() + 2 : last.end();
            var value = window(card, text.substring(from, to), start, end);
            result.add(new TimeExpression(from, last.end(), value));
        }
    }

    private static String clock(Matcher point, String inheritedPeriod) {
        String period = point.group("period") == null ? inheritedPeriod : point.group("period");
        int hour = Integer.parseInt(point.group("hour"));
        String minutes = point.group("digital") == null ? point.group("minute") : point.group("digital");
        int minute = minutes == null ? 0 : Integer.parseInt(minutes);
        if (point.group("half") != null) {
            minute = 30;
        }
        // 오전·오후가 없는 '2시~4시'에는 임의로 오전을 붙이지 않는다.
        if (hour > 23 || minute > 59 || (period == null && point.group("digital") == null && hour > 0 && hour < 12)) {
            return null;
        }
        if ("오전".equals(point.group("period"))) {
            if (hour > 12) {
                return null;
            }
            hour %= 12;
        } else if (period != null && !"오전".equals(period) && hour < 12) {
            hour += 12;
        }
        return LocalTime.of(hour, minute).toString();
    }

    private static Condition window(Input card, String span, String start, String end) {
        return new Condition("TIME_WINDOW", card.cardId(), Map.of("start", start, "end", end), span);
    }
}
