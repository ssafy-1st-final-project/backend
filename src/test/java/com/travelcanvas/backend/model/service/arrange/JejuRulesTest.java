package com.travelcanvas.backend.model.service.arrange;

import java.io.IOException;

import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class JejuRulesTest {

    private final JejuRules rules = new JejuRules(JsonMapper.builder().build());

    JejuRulesTest() throws IOException {
    }

    @ParameterizedTest
    @CsvSource({
            "제주시 애월읍, 새별오름, NA010100, 중산간·한라산, 자연·풍경",
            "서귀포시 안덕면, 제과점, FD030100, 서부, 카페·디저트",
            "제주시 한림읍, 식당, FD010100, 서부, 맛집",
            "제주시 구좌읍, 체험장, EX010100, 동부, 체험·액티비티",
            "서귀포시 성산읍, 호텔, AC010100, 동부, 숙박",
            "제주시 이도2동, 시장, SH010100, 제주시 도심·공항, 쇼핑",
            "서귀포시 중문동, 박물관, VE010100, 남부, 문화·역사",
            "제주시 추자면, 미상, UNKNOWN, UNCLASSIFIED, UNCLASSIFIED"
    })
    void followsTheExactPlaceBeforeTheText(String address, String place, String code, String region, String theme) {
        var card = new Card(1, "숙소", "다른 지역의 맛집", 21L, place, address, code, null, 0, 0, 0);
        var labels = rules.classify(card);
        assertThat(labels.region().key()).isEqualTo(region);
        assertThat(labels.theme().key()).isEqualTo(theme);
        assertThat(labels.region().sourceSpan()).isNull();
    }

    @Test
    void ambiguousCategoryDoesNotReadTheNameWithoutALocation() {
        var labels = rules.classify(new Card(1, "음식·카페", "성산 카페", null, null, null, null, null, 1, 1, 0));
        assertThat(labels.region()).isEqualTo(JejuRules.UNCLASSIFIED);
        assertThat(labels.theme()).isEqualTo(JejuRules.UNCLASSIFIED);
    }
}
