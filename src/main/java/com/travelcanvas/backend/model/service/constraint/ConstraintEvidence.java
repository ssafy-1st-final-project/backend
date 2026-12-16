package com.travelcanvas.backend.model.service.constraint;

import java.util.Collection;
import java.util.regex.Pattern;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;

/** 스텁은 원문 전체에서, 검증기는 모델이 인용한 범위에서 같은 근거를 찾는다. */
final class ConstraintEvidence {
    private static final Pattern NEXT = Pattern.compile(
            "(갔다가|들렀다가|보고|다음에?|이어서|(?:들른|방문한?|다녀온|본)\\s*후에?|→|->|then)\\s*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BEFORE = Pattern.compile(
            "\\s*(?:보다\\s*먼저|(?:에?\\s*가기|방문)?\\s*전에?)(?=\\s|[,.!?]|$)");
    private static final Pattern NAME_END = Pattern.compile(
            "(?:에(?:서)?|으?로|까지|부터|을|를|도|은|는|이나|나)?(?![\\p{L}\\p{N}])");
    private static final Pattern NEGATED = Pattern.compile(
            "(?:은|는|이|가)?\\s*(?:가야\\s*(?:하는|되는|할)\\s*(?:건|것은|게)?\\s*)?(?:아니|아님)");
    private static final Pattern NO_VISIT = Pattern.compile(
            "(?:은|는)?\\s*(?:안\\s*가|못\\s*가|가지\\s*(?:않|말|마)|갈\\s*필요\\s*없|가고\\s*싶지|빼자|제외)");

    private ConstraintEvidence() {
    }

    enum Preference {
        MUST_VISIT("무조건|꼭(?!대기)|반드시|필수|빼놓을\\s*수\\s*없"),
        NICE_TO_HAVE("시간(?:이|만)?\\s*(?:되면|나면|남으면|있으면)|여유가?\\s*(?:되면|있으면)|가능하(?:면|다면)"),
        AVOID("(?<![가-힣])별로|가지\\s*(?:말자|마)|빼(?:자|줘|주세요)|피하자|제외|가고\\s*싶지\\s*않|가기\\s*싫");

        private final Pattern cue;

        Preference(String regex) {
            cue = Pattern.compile(regex);
        }

        String find(Input card, String span) {
            String text = card.nameDesc();
            var match = cue.matcher(text);
            while (match.find()) {
                // '꼭 안 가도 돼'에서 '꼭'만 인용해도 원문의 부정 표현을 확인한다.
                if (covers(text, span, match.start(), match.end())
                        && !covers(text, card.placeName(), match.start(), match.end())
                        && !NEGATED.matcher(text).region(match.end(), text.length()).lookingAt()
                        && (this == AVOID || !NO_VISIT.matcher(text).region(match.end(), text.length()).lookingAt())) {
                    return match.group();
                }
            }
            return null;
        }
    }

    /** 순서 표현과 대상이 같은 인용 구간에 있고 원문의 그 위치에서만 후보가 하나로 정해져야 한다. */
    static String orderSpan(Input source, Input target, Collection<Input> cards, String span) {
        if (target == null || source.cardId() == target.cardId() || target.placeName() == null
                || target.placeName().isBlank() || !span.contains(target.placeName())) {
            return null;
        }
        String text = source.nameDesc();
        String name = target.placeName();
        for (int at = text.indexOf(name); at >= 0; at = text.indexOf(name, at + 1)) {
            int end = at + name.length();
            if (ambiguous(text, at, end, target, cards)) {
                continue;
            }
            var next = NEXT.matcher(text).region(0, at);
            if (next.find() && NAME_END.matcher(text).region(end, text.length()).lookingAt()
                    && covers(text, span, next.start(), end)) {
                return text.substring(next.start(), end);
            }
            var before = BEFORE.matcher(text).region(end, text.length());
            if ((at == 0 || !Character.isLetterOrDigit(text.codePointBefore(at))) && before.lookingAt()
                    && covers(text, span, at, before.end())) {
                return text.substring(at, before.end());
            }
        }
        return null;
    }

    private static boolean ambiguous(String text, int start, int end, Input target, Collection<Input> cards) {
        return cards.stream().anyMatch(other -> other.cardId() != target.cardId()
                && covers(text, other.placeName(), start, end));
    }

    /** 같은 문구가 반복될 수 있으므로 [start, end)를 포함하는 위치에서만 인용문이나 장소명을 찾는다. */
    private static boolean covers(String text, String phrase, int start, int end) {
        if (phrase == null || phrase.length() < end - start) {
            return false;
        }
        int at = text.indexOf(phrase, Math.max(0, end - phrase.length()));
        return at >= 0 && at <= start;
    }
}
