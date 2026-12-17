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

    /** 같은 위치에서 수치와 대상, 부정, 선택지를 확인한다. 날짜·시간대 수정은 원래 근거만 확인한다. */
    static Condition resolve(Input card, Collection<Input> cards, Condition item, boolean userEdit) {
        var expressions = find(card);
        String text = card.nameDesc();
        Condition match = null;
        for (int i = 0; i < expressions.size(); i++) {
            var current = expressions.get(i);
            if (!current.quotedBy(card, item)) {
                continue;
            }
            // '첫날 오전 말고'처럼 시간대 뒤의 부정은 함께 쓴 날짜에도 적용한다.
            var last = i + 1 < expressions.size() && current.pairsWithTime(text, expressions.get(i + 1))
                    ? expressions.get(i + 1) : current;
            if (!ConstraintEvidence.appliesToCard(card, cards, current.start(), last.end())) {
                continue;
            }
            String span = alternatives(text, expressions, i);
            if (span != null) {
                return span.codePointCount(0, span.length()) <= 100
                        ? new Condition("UNSUPPORTED", card.cardId(), Map.of(), span) : null;
            }
            if (match != null && !match.params().equals(current.value().params())) {
                return null;
            }
            match = current.value();
        }
        boolean editable = userEdit && ConstraintType.valueOf(item.type()).editableParams();
        return match != null && (editable || match.params().equals(item.params())) ? item : null;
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
