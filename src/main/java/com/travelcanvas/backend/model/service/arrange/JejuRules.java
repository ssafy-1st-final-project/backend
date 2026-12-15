package com.travelcanvas.backend.model.service.arrange;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse.Assignment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class JejuRules {
    static final String REGION = "REGION";
    static final String THEME = "THEME";
    static final String MOUNTAIN = "중산간·한라산";
    static final String UNKNOWN = "UNCLASSIFIED";
    static final Assignment UNCLASSIFIED = Assignment.builder().key(UNKNOWN).origin(UNKNOWN).build();
    private static final Pattern DISTRICT = Pattern.compile("([가-힣]+?)(?:[1-9]|[일이삼사])동$");
    private static final Pattern TOUR_CODE = Pattern.compile("[A-Z]{2}(?:[0-9]{2}|[0-9]{6})?");
    final Standards standards;
    private final Pattern genericRegionText;

    public JejuRules(JsonMapper json) throws IOException {
        var file = new ClassPathResource("eval/standards/jeju-arrangement.json");
        standards = json.readValue(file.getContentAsByteArray(), Standards.class);
        String themeWords = standards.themes().values().stream().flatMap(List::stream)
                .map(Pattern::quote).collect(Collectors.joining("|"));
        genericRegionText = Pattern.compile("(?:제주특별자치도|제주시|제주도|제주|서귀포시|서귀포|"
                + "관광지|음식|기타|휴양림|숲길|바다|거리|근처|주변|인근|추천|\\P{L}|" + themeWords + ")++");
    }

    /** 행정시 이름과 일반적인 테마 단어만 조합한 문구로는 권역을 좁힐 수 없다. */
    boolean hasRegionClue(String text) {
        return !genericRegionText.matcher(text).matches();
    }

    record Standards(Map<String, List<String>> regions, Map<String, List<String>> themes,
                     Map<String, String> categories, Map<String, String> tourCodes,
                     Map<String, String> contentTypes) {
    }

    public record Labels(Assignment region, Assignment theme) {
        public Assignment forAxis(String axis) {
            return REGION.equals(axis) ? region : theme;
        }
    }

    /** G0는 이름·설명과 모델에 의존하지 않는다. */
    public Labels classify(Card card) {
        if (card.placeId() == null) {
            return new Labels(UNCLASSIFIED, rule(standards.categories().get(card.category())));
        }
        return new Labels(rule(region(card)), rule(theme(card)));
    }

    private Assignment rule(String key) {
        return key == null ? UNCLASSIFIED : Assignment.builder().key(key).origin("RULE").build();
    }

    private String region(Card card) {
        String name = Objects.toString(card.placeName(), "");
        if (standards.regions().get(MOUNTAIN).stream().anyMatch(name::contains)) {
            return MOUNTAIN;
        }
        String address = Objects.toString(card.address(), "");
        for (String part : address.split("[\\s(),]+")) {
            if (part.equals("추자면")) {
                return null;
            }
            String district = DISTRICT.matcher(part).replaceFirst("$1동");
            for (var entry : standards.regions().entrySet()) {
                if (!MOUNTAIN.equals(entry.getKey()) && entry.getValue().contains(district)) {
                    return entry.getKey();
                }
            }
        }
        // 도로명 주소에서 동이 생략된 경우에도 읍·면이 있으면 시내로 추정하지 않는다.
        if (!address.matches(".*[가-힣]+[읍면](?:\\s.*|$)")) {
            if (address.contains("제주시 ")) {
                return "제주시 도심·공항";
            }
            if (address.contains("서귀포시 ")) {
                return "남부";
            }
        }
        return null;
    }

    private String theme(Card card) {
        String code = Objects.toString(card.lclsCode(), "");
        if (TOUR_CODE.matcher(code).matches()) {
            // 제과처럼 중분류보다 구체적인 소분류를 먼저 확인한다.
            for (int length : new int[] {8, 4, 2}) {
                if (code.length() >= length) {
                    String key = standards.tourCodes().get(code.substring(0, length));
                    if (key != null) {
                        return key;
                    }
                }
            }
        }
        return standards.contentTypes().get(card.contentTypeId());
    }

    Map<String, List<String>> options(String axis) {
        return REGION.equals(axis) ? standards.regions() : standards.themes();
    }
}
