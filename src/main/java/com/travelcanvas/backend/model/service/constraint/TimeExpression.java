package com.travelcanvas.backend.model.service.constraint;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;

/** 구절을 연결할 때는 오전·오후와 조사를 포함하고, 인용 검증은 의미가 확정되는 범위만 요구한다. */
record TimeExpression(int start, int requiredStart, int requiredEnd, Condition value) {
    // 아래 문맥 규칙은 개발용 스텁에서만 사용한다.
    private static final String NON_VISIT = "(?:대기|웨이팅|이동|운전|도보|차로|걸어서)";
    private static final Pattern BEFORE = Pattern.compile(
            "(?:\\d\\s*시|" + NON_VISIT + "(?:\\s*시간)?(?:에|로)?[은는이가도]?(?:\\s*[:：])?(?:\\s*(?:약|대략|평균))?)\\s*$");
    private static final Pattern AFTER = Pattern.compile("\\s*(?:(?:정도|가량|쯤)\\s*)?" + NON_VISIT);
    private static final Pattern OR = Pattern.compile("에?\\s*(?:또는|혹은|아니면|이?나)\\s*");
    private static final Pattern DAY_SUFFIX = Pattern.compile("\\s*에?[은는도]?\\s*");

    TimeExpression(int start, int requiredEnd, Condition value) {
        this(start, start, requiredEnd, value);
    }

    static List<TimeExpression> find(Input card) {
        var result = new ArrayList<TimeExpression>();
        NumericEvidence.collect(card, result);
        TimeWindows.collect(card, result);
        result.sort(Comparator.comparingInt(TimeExpression::start));
        return result;
    }

    private int end() {
        return requiredStart + value.sourceSpan().length();
    }

    boolean quotedBy(Input card, Condition item) {
        return value.sameSubject(item) && ConstraintEvidence.covers(card.nameDesc(), item.sourceSpan(),
                requiredStart, requiredEnd);
    }

    /** 원문 전체에서 찾은 숫자와 단위가 인용문에 온전히 들어 있어야 한다. */
    static boolean matchesValue(Input card, Condition item, boolean editedValue) {
        Condition match = null;
        for (var expression : find(card)) {
            if (!expression.quotedBy(card, item)) {
                continue;
            }
            if (match != null && !match.params().equals(expression.value().params())) {
                return false;
            }
            match = expression.value();
        }
        return match != null && (editedValue || match.params().equals(item.params()));
    }

    /** 모델이 지원하지 않는다고 표시한 구간에 같은 유형의 서로 다른 값이 있는지 확인한다. */
    static boolean hasMultipleValues(Input card, Condition edit, Condition unsupported) {
        return find(card).stream().filter(e -> e.value().sameSubject(edit))
                .filter(e -> ConstraintEvidence.covers(card.nameDesc(), unsupported.sourceSpan(),
                        e.requiredStart(), e.requiredEnd()))
                .map(e -> e.value().params()).distinct().limit(2).count() > 1;
    }

    /** 개발용 스텁에서만 문맥과 부정, 선택 표현을 해석한다. */
    static List<Condition> forStub(Input card, Collection<Input> cards) {
        var expressions = find(card);
        var result = new ArrayList<Condition>();
        String text = card.nameDesc();
        for (int i = 0; i < expressions.size(); i++) {
            var current = expressions.get(i);
            var last = i + 1 < expressions.size() && current.pairsWithTime(text, expressions.get(i + 1))
                    ? expressions.get(i + 1) : current;
            boolean duration = "DURATION".equals(current.value().type());
            if (duration && !isVisit(text, current.start(), current.end())) {
                continue;
            }
            if (!ConstraintEvidence.appliesToCard(card, cards, current.start(), last.end())) {
                continue;
            }
            String span = alternatives(text, expressions, i);
            if (span == null) {
                result.add(current.value());
            } else if (span.codePointCount(0, span.length()) <= 100) {
                var choice = new Condition("UNSUPPORTED", card.cardId(), Map.of(), span);
                if (!result.contains(choice)) {
                    result.add(choice);
                }
            }
        }
        return result;
    }

    private static boolean isVisit(String text, int start, int end) {
        return !BEFORE.matcher(text).region(0, start).find()
                && !AFTER.matcher(text).region(end, text.length()).lookingAt();
    }

    /** '첫날 오전 또는 둘째 날 오후'에서 날짜와 시간대를 서로 다른 선택지에서 가져오지 않는다. */
    private static String alternatives(String text, List<TimeExpression> expressions, int index) {
        int from = index;
        int to = index;
        while (from > 0 && expressions.get(from - 1).joins(text, expressions.get(from))) {
            from--;
        }
        while (to + 1 < expressions.size() && expressions.get(to).joins(text, expressions.get(to + 1))) {
            to++;
        }
        if (from == to) {
            return null;
        }
        String span = text.substring(expressions.get(from).start(), expressions.get(to).end());
        return OR.matcher(span).find() ? span : null;
    }

    private boolean joins(String text, TimeExpression next) {
        return pairsWithTime(text, next)
                || end() <= next.start() && OR.matcher(text).region(end(), next.start()).matches();
    }

    private boolean pairsWithTime(String text, TimeExpression next) {
        return "DAY_PIN".equals(value.type()) && end() <= next.start()
                && ("TIME_WINDOW".equals(next.value().type()) || "MEAL_SLOT".equals(next.value().type()))
                && DAY_SUFFIX.matcher(text).region(end(), next.start()).matches();
    }
}
