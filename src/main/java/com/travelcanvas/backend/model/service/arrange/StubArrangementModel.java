package com.travelcanvas.backend.model.service.arrange;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.json.JsonMapper;

/** 네트워크 없이 같은 JSON 입출력과 근거 검증을 실행하는 개발용 모델이다. */
@RequiredArgsConstructor
class StubArrangementModel implements ArrangementModel {
    // 읍·면 이름 앞에는 도와 행정시 이름이 공백 없이 이어질 수 있다.
    private static final String DISTRICT_PREFIX = "(?<![가-힣])(?:제주특별자치도|제주도|제주)?(?:제주시|서귀포시?)?";
    private final JejuRules rules;
    private final JsonMapper json;

    @Override
    public String name() {
        return "stub";
    }

    @Override
    public Answer call(String system, String input) {
        var assignments = new ArrayList<Map<String, Object>>();
        for (var card : json.readValue(input, Input[].class)) {
            for (String axis : card.axes()) {
                var match = JejuRules.REGION.equals(axis) ? region(card.nameDesc()) : theme(card.nameDesc());
                if (match != null) {
                    assignments.add(Map.of("cardId", card.cardId(), "axis", axis,
                            "key", match.key(), "sourceSpan", match.span()));
                }
            }
        }
        return new Answer(json.writeValueAsString(Map.of("assignments", assignments)), 0, 0);
    }

    private Match region(String text) {
        var matches = new ArrayList<Match>();
        for (var entry : rules.standards.regions().entrySet()) {
            for (String district : entry.getValue()) {
                if (entry.getKey().equals(JejuRules.MOUNTAIN) && List.of("오름", "숲길", "휴양림").contains(district)) {
                    continue;
                }
                boolean hasSuffix = district.endsWith("읍") || district.endsWith("면");
                String span = hasSuffix ? district.substring(0, district.length() - 1) : district;
                if (!text.contains(span)) {
                    continue;
                }
                // '새우도'처럼 다른 단어 안에 우연히 포함된 지명은 제외한다.
                if (hasSuffix && !Pattern.compile(DISTRICT_PREFIX + Pattern.quote(span)).matcher(text).find()) {
                    continue;
                }
                matches.add(new Match(entry.getKey(), span));
                break;
            }
        }
        if (matches.size() == 1) {
            return matches.getFirst();
        }
        if (matches.isEmpty()) {
            for (String city : List.of("제주공항", "제주시청", "제주시 시내", "서귀포 시내")) {
                if (text.contains(city)) {
                    return new Match(city.startsWith("제주") ? "제주시 도심·공항" : "남부", city);
                }
            }
        }
        return null;
    }

    private Match theme(String text) {
        // 카페거리는 개별 카페가 아니다. 같은 문장에 따로 언급된 카페는 남긴다.
        text = text.replaceAll("카페\\s*거리", " ");
        for (String theme : List.of("카페·디저트", "맛집", "쇼핑", "숙박", "체험·액티비티", "문화·역사", "자연·풍경")) {
            for (String keyword : rules.standards.themes().get(theme)) {
                if (text.contains(keyword)) {
                    return new Match(theme, keyword);
                }
            }
        }
        return null;
    }

    private record Match(String key, String span) {
    }
}
