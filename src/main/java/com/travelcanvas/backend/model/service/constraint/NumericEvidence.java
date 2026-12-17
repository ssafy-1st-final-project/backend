package com.travelcanvas.backend.model.service.constraint;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;

/** 날짜와 체류시간은 원문에서 단위까지 읽고 인용 범위를 확인한다. */
final class NumericEvidence {
    private static final Pattern DAY = Pattern.compile("(?<!\\d)(\\d{1,3})\\s*일\\s*차|(?:첫|둘째|셋째|마지막)\\s*날");
    private static final Pattern DURATION = Pattern.compile(
            "(?<![\\d.])(?:(?<hours>\\d{1,2}(?:\\.\\d+)?)\\s*시간"
                    + "(?:\\s*(?:(?<extra>\\d{1,2})\\s*분|(?<half>반)"
                    + "(?=$|[^가-힣]|[이은을도만에쯤씩]|으로|짜리|정도|가량|동안)))?"
                    + "|(?<minutes>\\d{1,4})\\s*분)");
    private static final String NON_VISIT = "(?:대기|웨이팅|이동|운전|도보|차로|걸어서)";
    private static final Pattern BEFORE = Pattern.compile(
            "(?:\\d\\s*시|" + NON_VISIT + "(?:\\s*시간)?(?:에|로)?[은는이가도]?(?:\\s*[:：])?(?:\\s*(?:약|대략|평균))?)\\s*$");
    private static final Pattern AFTER = Pattern.compile("\\s*(?:(?:정도|가량|쯤)\\s*)?" + NON_VISIT);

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
            int minutes = minutes(duration);
            if (minutes > 0) {
                var value = new Condition("DURATION", card.cardId(), Map.of("minutes", minutes), duration.group());
                result.add(new TimeExpression(duration.start(), duration.end(), value));
            }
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

    /** 시간 단위의 소수를 분으로 정확히 환산할 수 없으면 반올림하지 않는다. */
    private static int minutes(MatchResult match) {
        if (match.group("hours") == null) {
            return Integer.parseInt(match.group("minutes"));
        }
        var minutes = new BigDecimal(match.group("hours")).multiply(BigDecimal.valueOf(60)).stripTrailingZeros();
        if (minutes.scale() > 0) {
            return 0;
        }
        int extra = match.group("extra") == null ? 0 : Integer.parseInt(match.group("extra"));
        return minutes.intValueExact() + (match.group("half") == null ? extra : 30);
    }
}
