package com.travelcanvas.backend.model.service.constraint;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;

/** 인용에 꼭 필요한 구간과 조사를 포함한 원문을 구분한다. '저녁에'는 '저녁'만 인용해도 된다. */
record TimeExpression(int start, int requiredEnd, Condition value) {
    private static final Pattern OR = Pattern.compile("에?\\s*(?:또는|혹은|아니면|이?나)\\s*");

    static List<TimeExpression> find(Input card) {
        var result = new ArrayList<TimeExpression>();
        NumericEvidence.collect(card, result);
        TimeWindows.collect(card, result);
        result.sort(Comparator.comparingInt(TimeExpression::start));
        return result;
    }

    private int end() {
        return start + value.sourceSpan().length();
    }

    boolean quotedBy(Input card, Condition item) {
        return value.sameSubject(item) && ConstraintEvidence.covers(card.nameDesc(), item.sourceSpan(),
                start, requiredEnd);
    }

    /** 같은 위치에서 수치와 대상, 부정, 선택지를 확인한다. 날짜·시간대 수정은 원래 근거만 확인한다. */
    static Condition resolve(Input card, Collection<Input> cards, Condition item, boolean userEdit) {
        var expressions = find(card);
        String text = card.nameDesc();
        Condition match = null;
        for (int i = 0; i < expressions.size(); i++) {
            var current = expressions.get(i);
            if (!current.quotedBy(card, item)
                    || !ConstraintEvidence.appliesToCard(card, cards, current.start(), current.end())) {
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
        boolean editable = userEdit && ("TIME_WINDOW".equals(item.type()) || "DAY_PIN".equals(item.type()));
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
        if (end() > next.start()) {
            return false;
        }
        String between = text.substring(end(), next.start());
        return OR.matcher(between).matches() || "DAY_PIN".equals(value.type()) && between.isBlank()
                && ("TIME_WINDOW".equals(next.value().type()) || "MEAL_SLOT".equals(next.value().type()));
    }
}
