package com.travelcanvas.backend.model.service.constraint;

import java.util.ArrayList;
import java.util.List;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;

/** 날짜·시간·체류시간의 수치와 인용에 필요한 원문 범위를 함께 보관한다. */
record TimeExpression(int requiredStart, int requiredEnd, Condition value) {
    static List<TimeExpression> find(Input card) {
        var result = new ArrayList<TimeExpression>();
        NumericEvidence.collect(card, result);
        TimeWindows.collect(card, result);
        return result;
    }

    boolean quotedBy(Input card, Condition item) {
        return value.sameSubject(item) && covers(card.nameDesc(), item.sourceSpan(),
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
                .filter(e -> covers(card.nameDesc(), unsupported.sourceSpan(),
                        e.requiredStart(), e.requiredEnd()))
                .map(e -> e.value().params()).distinct().limit(2).count() > 1;
    }

    /** 같은 문구가 반복될 수 있으므로 [start, end)를 포함하는 위치에서만 인용문을 찾는다. */
    static boolean covers(String text, String phrase, int start, int end) {
        if (phrase == null || phrase.length() < end - start) {
            return false;
        }
        int at = text.indexOf(phrase, Math.max(0, end - phrase.length()));
        return at >= 0 && at <= start;
    }
}
