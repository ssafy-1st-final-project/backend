package com.travelcanvas.backend.model.service.place;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

@Component
@Lazy
@ConditionalOnProperty(name = "travel-canvas.tour-api.import-enabled", havingValue = "true")
class TourApiClient {

    private static final String BASE_URL = "https://apis.data.go.kr/B551011/KorService2";
    private final RestClient client;
    private final String serviceKey;

    TourApiClient(@Value("${TOURAPI_SERVICE_KEY:}") String serviceKey) {
        if (serviceKey.isBlank()) {
            throw new IllegalStateException("TourAPI 적재에 필요한 TOURAPI_SERVICE_KEY가 비어 있습니다.");
        }
        // 포털의 인코딩 키도 받되, URI를 만들 때 쿼리 값을 한 번만 인코딩한다.
        this.serviceKey = URLDecoder.decode(serviceKey.strip().replace("+", "%2B"), StandardCharsets.UTF_8);
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.client = RestClient.builder().requestFactory(factory).baseUrl(BASE_URL).build();
    }

    /** 법정동 시도 코드 50으로 제주 장소만 조회한다. */
    Stream<JsonNode> listJejuPlaces(String contentTypeId, int limit) {
        return fetch("/areaBasedList2", Map.of("lDongRegnCd", "50", "contentTypeId", contentTypeId,
                "pageNo", "1", "numOfRows", Integer.toString(limit), "arrange", "A"));
    }

    JsonNode placeDetails(String externalId, String contentTypeId) {
        return fetch("/detailIntro2", Map.of("contentId", externalId, "contentTypeId", contentTypeId))
                .findFirst().orElse(null);
    }

    /** 오류에 인증키가 포함된 요청 URI나 외부 응답 원문을 남기지 않는다. */
    private Stream<JsonNode> fetch(String path, Map<String, String> query) {
        JsonNode payload;
        try {
            payload = client.get().uri(builder -> {
                builder.path(path).queryParam("serviceKey", "{key}").queryParam("MobileOS", "ETC")
                        .queryParam("MobileApp", "TravelCanvas").queryParam("_type", "json");
                query.forEach((name, value) -> builder.queryParam(name, value));
                return builder.build(Map.of("key", serviceKey));
            }).retrieve().body(JsonNode.class);
        } catch (RestClientException ex) {
            throw new IllegalStateException("TourAPI " + path + " 요청에 실패했습니다.");
        }
        if (payload == null || !"0000".equals(payload.path("response").path("header").path("resultCode").asText())) {
            throw new IllegalStateException("TourAPI " + path + " 응답이 성공 형식이 아닙니다.");
        }
        var items = payload.path("response").path("body").path("items").path("item");
        if (items.isArray()) {
            return items.valueStream();
        }
        if (items.isObject()) {
            return Stream.of(items);
        }
        return Stream.empty();
    }
}
