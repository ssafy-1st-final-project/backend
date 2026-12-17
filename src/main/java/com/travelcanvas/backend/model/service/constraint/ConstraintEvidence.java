package com.travelcanvas.backend.model.service.constraint;

import java.util.Collection;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;

/** 스텁은 원문 전체에서, 검증기는 모델이 인용한 범위에서 같은 근거를 찾는다. */
final class ConstraintEvidence {
    private static final String NEXT_CUE =
            "(갔다가|들렀다가|보고|다음에?|이어서|(?:들른|방문한?|다녀온|본)\\s*후에?|→|->|then)";
    private static final Pattern NEXT = Pattern.compile(NEXT_CUE + "\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern BEFORE = Pattern.compile(
            "\\s*(?:보다\\s*먼저|(?:에?\\s*가기|방문)?\\s*전에?)(?=\\s|[,.!?]|$)");
    private static final Pattern NAME_END = Pattern.compile(
            "(?:에(?:서)?|으?로|까지|부터|을|를|도|은|는|이나|나)?(?![\\p{L}\\p{N}])");
    private static final String PUNCTUATION = "[.,!?;\\r\\n]";
    private static final Pattern SOURCE_RESET = Pattern.compile(PUNCTUATION + "|여기|여긴|여길|이곳");
    private static final Pattern SOURCE_END = Pattern.compile(PUNCTUATION + "|" + NEXT_CUE, Pattern.CASE_INSENSITIVE);
    private static final String OBLIGATION = "(?:가|방문해|들러|포함해|넣어)야\\s*(?:하는|되는|할)";
    private static final Pattern NEGATED = Pattern.compile(
            "[은는이가]?\\s*(?:" + OBLIGATION + "\\s*(?:건|것은|게)?\\s*)?(?:아니(?!면)|아님)");
    private static final Pattern NO_VISIT = Pattern.compile(
            "[은는]?\\s*(?:(?:안|못)\\s*(?:가|방문|들르|포함|넣)|(?:방문|포함)[은는을]?\\s*(?:안|못)\\s*[하해]"
                    + "|(?:가|방문하|들르|포함하|넣)지\\s*(?:않|말|마)"
                    + "|(?:갈|방문할|들를|포함할|넣을|" + OBLIGATION + ")\\s*필요[는가도]?\\s*없"
                    + "|가고\\s*싶지|말고|대신|빼(?:자|고|줘)|제외)");
    private static final Pattern VISIT = Pattern.compile(
            "(?:^|\\s)(?:(?<negative>안|못)\\s*)?"
                    + "(?:가[야고는보볼봐요]|갔다|(?:가자|갈(?:래|게|까|거야)?)요?(?![\\p{L}\\p{N}])"
                    + "|들[러르렀]|다녀|(?:방문|포함)(?=$|[^가-힣]|[하해한할함합했은을])|넣|코스)");
    private static final Pattern VISIT_SUBJECT = Pattern.compile("(?:^|" + SOURCE_RESET + "|방문|코스)[은는도를을]?\\s*$");
    private static final Pattern SHORT_END = Pattern.compile("(?:이야|야|지|입니다)?\\s*(?:" + PUNCTUATION + "|$)");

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

        String find(Input card, String span, Collection<Input> cards) {
            String text = card.nameDesc();
            var match = cue.matcher(text);
            while (match.find()) {
                int end = clauseEnd(text, match.end());
                if (!covers(text, span, match.start(), match.end())
                        || covers(text, card.placeName(), match.start(), match.end())
                        || !refersToCurrentCard(card, cards, match.start(), end)) {
                    continue;
                }
                // '꼭 안 가도 돼'에서 '꼭'만 인용해도 원문의 부정 표현을 확인한다.
                if ((this != MUST_VISIT || expressesVisit(card, match, end))
                        && !NEGATED.matcher(text).region(match.end(), text.length()).lookingAt()
                        && (this == AVOID || !NO_VISIT.matcher(text).region(match.end(), text.length()).lookingAt())) {
                    return match.group();
                }
            }
            return null;
        }

        // 방문 표현이 생략된 '여긴 꼭'은 허용하되 '주차권 필수' 같은 다른 의무는 제외한다.
        private static boolean expressesVisit(Input card, MatchResult cue, int clauseEnd) {
            String text = card.nameDesc();
            var visit = VISIT.matcher(text).region(cue.end(), clauseEnd);
            if (visit.find()) {
                // 강조어와 동사 사이에 장소명이 있어도 방문 동사 앞뒤의 부정을 확인한다.
                return visit.group("negative") == null
                        && !NO_VISIT.matcher(text).region(visit.start(), clauseEnd).lookingAt()
                        && !NEGATED.matcher(text).region(visit.start(), clauseEnd).lookingAt();
            }
            if (!SHORT_END.matcher(text).region(cue.end(), text.length()).lookingAt()
                    && !cue.group().startsWith("빼놓을")) {
                return false;
            }
            String subject = text.substring(0, cue.start());
            if (card.placeName() != null && !card.placeName().isBlank()) {
                subject = subject.replace(card.placeName(), "여기");
            }
            return VISIT_SUBJECT.matcher(subject).find();
        }
    }

    static final List<WeatherCue> WEATHER = List.of(
            new WeatherCue("RAIN", Pattern.compile("(?<![가-힣])비가?\\s*(?:오면|내리면|오는\\s*날|올\\s*때)")),
            new WeatherCue("CLEAR", Pattern.compile("맑(?:으면|은\\s*날|을\\s*때)")));

    record WeatherCue(String weather, Pattern pattern) {
        /** 인용한 날씨 표현의 위치에서 대상과 부정을 확인한다. */
        String find(Input card, String span, Collection<Input> cards) {
            String text = card.nameDesc();
            var cue = pattern.matcher(text);
            while (cue.find()) {
                if (covers(text, span, cue.start(), cue.end()) && appliesToCard(card, cards, cue.start(), cue.end())) {
                    return cue.group();
                }
            }
            return null;
        }
    }

    static boolean matchesWeather(Input card, Condition item, Collection<Input> cards) {
        return WEATHER.stream().anyMatch(cue -> cue.weather().equals(item.params().get("weather"))
                && cue.find(card, item.sourceSpan(), cards) != null);
    }

    static boolean appliesToCard(Input card, Collection<Input> cards, int start, int end) {
        String text = card.nameDesc();
        return refersToCurrentCard(card, cards, start, clauseEnd(text, end))
                && !NO_VISIT.matcher(text).region(end, text.length()).lookingAt()
                && !NEGATED.matcher(text).region(end, text.length()).lookingAt();
    }

    // '여기 꼭 갔다가 성산일출봉'에서는 순서 표현까지만 현재 카드의 조건에 포함한다.
    private static int clauseEnd(String text, int from) {
        var boundary = SOURCE_END.matcher(text).region(from, text.length());
        return boundary.find() ? boundary.end() : text.length();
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
            var suffix = NAME_END.matcher(text).region(end, text.length());
            if (next.find() && suffix.lookingAt() && covers(text, span, next.start(), end)
                    && matchesOrderContext(source, cards, next.start(), suffix.end())) {
                return text.substring(next.start(), end);
            }
            var before = BEFORE.matcher(text).region(end, text.length());
            if ((at == 0 || !Character.isLetterOrDigit(text.codePointBefore(at))) && before.lookingAt()
                    && covers(text, span, at, before.end()) && matchesOrderContext(source, cards, at, before.end())) {
                return text.substring(at, before.end());
            }
        }
        return null;
    }

    private static boolean matchesOrderContext(Input source, Collection<Input> cards, int start, int end) {
        String text = source.nameDesc();
        return refersToCurrentCard(source, cards, start, start)
                && !NEGATED.matcher(text).region(end, text.length()).lookingAt()
                && !NO_VISIT.matcher(text).region(end, text.length()).lookingAt();
    }

    private static boolean refersToCurrentCard(Input source, Collection<Input> cards, int start, int end) {
        String text = source.nameDesc();
        var reset = SOURCE_RESET.matcher(text).region(0, start);
        int from = 0;
        while (reset.find()) {
            from = reset.end();
        }
        for (var card : cards) {
            String name = card.placeName();
            if (card.cardId() == source.cardId() || name == null || name.isBlank()) {
                continue;
            }
            for (int at = text.indexOf(name, from, end); at >= 0; at = text.indexOf(name, at + 1, end)) {
                if (!covers(text, source.placeName(), at, at + name.length())) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean ambiguous(String text, int start, int end, Input target, Collection<Input> cards) {
        return cards.stream().anyMatch(other -> other.cardId() != target.cardId()
                && covers(text, other.placeName(), start, end));
    }

    /** 같은 문구가 반복될 수 있으므로 [start, end)를 포함하는 위치에서만 인용문이나 장소명을 찾는다. */
    static boolean covers(String text, String phrase, int start, int end) {
        if (phrase == null || phrase.length() < end - start) {
            return false;
        }
        int at = text.indexOf(phrase, Math.max(0, end - phrase.length()));
        return at >= 0 && at <= start;
    }
}
