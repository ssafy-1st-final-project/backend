package com.travelcanvas.backend.model.service.constraint;

import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;

/** 날짜와 체류시간은 원문에서 단위까지 읽고 인용 범위를 확인한다. */
final class NumericEvidence {
    private static final Pattern DAY = Pattern.compile("(?<!\\d)(\\d{1,3})\\s*일\\s*차|(?:첫|둘째|셋째|마지막)\\s*날");
    private static final Pattern DURATION = Pattern.compile(
            "(?<!\\d)(?:(\\d{1,2})\\s*시간(?:\\s*(\\d{1,2})\\s*분)?|(\\d{1,4})\\s*분)");
    private static final String NON_VISIT = "(?:대기|웨이팅|이동|운전|도보|차로|걸어서)";
    private static final Pattern BEFORE = Pattern.compile(
            "(?:\\d\\s*시|" + NON_VISIT + "(?:\\s*시간)?[은는이]?\\s*[:：]?)\\s*$");
    private static final Pattern AFTER = Pattern.compile("\\s*" + NON_VISIT);

    private NumericEvidence() {
    }

    static void collect(Input card, List<TimeExpression> result) {
        var day = DAY.matcher(card.nameDesc());
        while (day.find()) {
            var value = new Condition("DAY_PIN", card.cardId(), Map.of("day", dayNumber(day)), day.group());
            result.add(new TimeExpression(day.start(), day.end(), value));
        }
        var duration = DURATION.matcher(card.nameDesc());
        while (duration.find()) {
            if (!visitDuration(card.nameDesc(), duration)) {
                continue;
            }
            var value = new Condition("DURATION", card.cardId(),
                    Map.of("minutes", minutes(duration)), duration.group());
            result.add(new TimeExpression(duration.start(), duration.end(), value));
        }
    }

    static boolean sameDay(String text, String left, String right) {
        return DAY.matcher(text).results().anyMatch(m -> ConstraintEvidence.covers(text, left, m.start(), m.end())
                && ConstraintEvidence.covers(text, right, m.start(), m.end()));
    }

    private static boolean visitDuration(String text, MatchResult match) {
        return !BEFORE.matcher(text).region(0, match.start()).find()
                && !AFTER.matcher(text).region(match.end(), text.length()).lookingAt();
    }

    private static int dayNumber(MatchResult match) {
        if (match.group(1) != null) {
            return Integer.parseInt(match.group(1));
        }
        if (match.group().startsWith("마지막")) {
            return -1;
        }
        if (match.group().startsWith("첫")) {
            return 1;
        }
        return match.group().startsWith("둘") ? 2 : 3;
    }

    private static int minutes(MatchResult match) {
        if (match.group(1) == null) {
            return Integer.parseInt(match.group(3));
        }
        int hours = Integer.parseInt(match.group(1));
        return hours * 60 + (match.group(2) == null ? 0 : Integer.parseInt(match.group(2)));
    }
}
