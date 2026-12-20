package com.travelcanvas.backend.model.service.place;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dao.PlaceMapper;
import com.travelcanvas.backend.model.dao.PlaceMapper.TourPlace;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.util.StringUtils;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Service
@ConditionalOnProperty(name = "travel-canvas.tour-api.import-enabled", havingValue = "true")
class TourPlaceImporter implements ApplicationRunner {

    private final TourApiClient tourApi;
    private final PlaceMapper places;
    private final TransactionOperations transactions;
    private final JsonMapper json;
    private final int perType;
    private final String datasetFile;

    TourPlaceImporter(@Lazy TourApiClient tourApi, PlaceMapper places, TransactionOperations transactions,
                      JsonMapper json, @Value("${travel-canvas.tour-api.places-per-type:3}") int perType,
                      @Value("${travel-canvas.tour-api.dataset-file:}") String datasetFile) {
        if (perType < 1 || perType > 50) {
            throw new IllegalArgumentException("TourAPI 장소 수는 유형당 1~50곳으로 지정해 주세요.");
        }
        this.tourApi = tourApi;
        this.places = places;
        this.transactions = transactions;
        this.json = json;
        this.perType = perType;
        this.datasetFile = datasetFile;
    }

    /** 전체 입력을 준비한 뒤 한 트랜잭션으로 장소를 저장한다. */
    @Override
    public void run(ApplicationArguments args) {
        var imported = datasetFile.isBlank() ? fetchSamples() : readDataset();
        transactions.executeWithoutResult(status -> imported.forEach(place -> {
            var hours = place.openingHours();
            places.upsertTourPlace(place, hours == null || hours.isNull() ? null : hours.toString());
        }));
        log.info("TourAPI 제주 장소 {}곳 저장 완료", imported.size());
    }

    private List<TourPlace> fetchSamples() {
        var samples = List.of("32", "39", "12").stream()
                .flatMap(type -> tourApi.listJejuPlaces(type, perType).map(place -> mapPlace(place, type)))
                .toList();
        if (samples.size() != 3 * perType) {
            throw new IllegalStateException("TourAPI에서 요청한 수만큼 제주 장소를 받지 못했습니다.");
        }
        return samples;
    }

    /** 고정 목록의 콘텐츠 ID를 검사해 같은 데이터로 적재를 재현할 수 있게 한다. */
    private List<TourPlace> readDataset() {
        List<TourPlace> dataset;
        try (var input = Files.newInputStream(Path.of(datasetFile))) {
            dataset = json.readValue(input, new TypeReference<List<TourPlace>>() { });
        } catch (IOException ex) {
            throw new IllegalStateException("TourAPI 장소 데이터 파일을 읽지 못했습니다.", ex);
        }
        var ids = new HashSet<String>();
        if (dataset == null || dataset.isEmpty() || dataset.stream().anyMatch(place ->
                place == null || !StringUtils.hasText(place.externalId()) || !ids.add(place.externalId()))) {
            throw new IllegalStateException("TourAPI 장소 데이터에 콘텐츠 ID가 비어 있거나 중복된 항목이 있습니다.");
        }
        for (var place : dataset) {
            var hours = place.openingHours();
            if (hours != null && !hours.isNull() && (!hours.isObject()
                    || (!hours.isEmpty() && !OpeningHours.hasVerifiedWeek(hours)))) {
                throw new IllegalStateException("TourAPI 운영시간 형식이 잘못되었습니다. 콘텐츠 ID " + place.externalId());
            }
        }
        return dataset;
    }

    private TourPlace mapPlace(JsonNode place, String type) {
        var id = field(place, "contentid");
        var name = field(place, "title");
        var latitude = field(place, "mapy");
        var longitude = field(place, "mapx");
        if (id == null || name == null || latitude == null || longitude == null) {
            throw new IllegalStateException("TourAPI 장소의 식별자, 이름 또는 좌표가 비어 있습니다.");
        }
        var hours = openingHours(tourApi.placeDetails(id, type), type);
        return new TourPlace(id, name, field(place, "addr1"), field(place, "lclsSystm3"), type,
                new BigDecimal(latitude), new BigDecimal(longitude), hours, null);
    }

    /** 운영시간과 휴무 원문을 보존하며 숙소 체크인 시간은 운영시간으로 쓰지 않는다. */
    private String openingHours(JsonNode details, String contentTypeId) {
        var fields = switch (contentTypeId) {
            case "12" -> List.of("usetime", "restdate");
            case "39" -> List.of("opentimefood", "restdatefood");
            default -> List.<String>of();
        };
        var raw = fields.stream().map(name -> field(details, name)).filter(Objects::nonNull)
                .collect(Collectors.joining("\n"));
        return raw.isEmpty() ? null : raw;
    }

    private String field(JsonNode node, String key) {
        var value = node == null ? "" : node.path(key).asText("").strip();
        return value.isEmpty() ? null : value;
    }
}
