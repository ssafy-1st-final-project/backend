package com.travelcanvas.backend.model.service.constraint;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;

/** 시스템 메시지, 스텁과 원문 검증에서 같은 시간대 표를 쓴다. */
final class TimeWindows {
    private static final Pattern CLOCK = Pattern.compile("(?:[01]\\d|2[0-3]):[0-5]\\d");
    private static final Pattern INTERVAL = Pattern.compile(
            "(?<!\\d)(\\d\\d:\\d\\d)\\s*[~–-]\\s*(\\d\\d:\\d\\d)(?!\\d)");
    private static final List<Period> PERIODS = List.of(
            new Period("오전", Pattern.compile("오전(?:에|\\s*일찍)?"), "09:00", "12:00"),
            new Period("오후", Pattern.compile("오후에?"), "12:00", "17:00"),
            new Period("저녁", Pattern.compile("저녁(?!은|\\s*식사)에?"), "17:00", "21:00"),
            new Period("밤", Pattern.compile("(?<![가-힣])밤(?=에|쯤|늦게|부터|까지|[^가-힣]|$)에?"), "19:00", "23:59"));

    private record Period(String label, Pattern cue, String start, String end) {
    }

    private TimeWindows() {
    }

    static String promptTable() {
        return PERIODS.stream().map(p -> p.label() + " " + p.start() + "~" + p.end())
                .collect(Collectors.joining(", "));
    }

    static boolean valid(String start, String end) {
        return CLOCK.matcher(start).matches() && CLOCK.matcher(end).matches() && start.compareTo(end) < 0;
    }

    /** 같은 구절에 시각이 명시되면 '오전 10:00~11:00'을 두 조건으로 만들지 않는다. */
    static List<Condition> find(Input card, String span) {
        String text = card.nameDesc();
        var result = new ArrayList<Condition>();
        var interval = INTERVAL.matcher(text);
        while (interval.find()) {
            if (ConstraintEvidence.covers(text, span, interval.start(), interval.end())) {
                result.add(window(card, interval.group(), interval.group(1), interval.group(2)));
            }
        }
        for (var period : PERIODS) {
            var cue = period.cue().matcher(text);
            while (cue.find()) {
                if (!ConstraintEvidence.covers(text, span, cue.start(), cue.start() + period.label().length())) {
                    continue;
                }
                String following = text.substring(cue.end()).stripLeading();
                if (!INTERVAL.matcher(following).lookingAt()) {
                    result.add(window(card, cue.group(), period.start(), period.end()));
                    break;
                }
            }
        }
        return result;
    }

    private static Condition window(Input card, String span, String start, String end) {
        return new Condition("TIME_WINDOW", card.cardId(), Map.of("start", start, "end", end), span);
    }
}
