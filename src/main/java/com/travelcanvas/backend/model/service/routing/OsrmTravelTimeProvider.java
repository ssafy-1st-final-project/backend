package com.travelcanvas.backend.model.service.routing;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dao.PlaceMapper;
import com.travelcanvas.backend.model.dao.PlaceMapper.Coordinates;
import com.travelcanvas.backend.model.service.itinerary.TravelTimeProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

@Component
class OsrmTravelTimeProvider implements TravelTimeProvider {

    // DB에 숙소 ID가 없을 때 일정 입력 안에서만 제주국제공항 여객터미널을 0으로 식별한다.
    private static final Coordinates JEJU_AIRPORT =
            new Coordinates(0L, new BigDecimal("126.492630"), new BigDecimal("33.506310"));

    private final PlaceMapper places;
    private final RestClient client;

    OsrmTravelTimeProvider(PlaceMapper places, @Value("${travel-canvas.routing.osrm-base-url}") String baseUrl) {
        this.places = places;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder().requestFactory(factory).baseUrl(baseUrl).build();
    }

    /** 출발지와 후보 장소의 순서를 고정해 OSRM의 행과 열을 같은 장소 ID에 연결한다. */
    @Override
    public Optional<Matrix> resolve(Long lodgingId, List<Long> candidatePlaceIds) {
        long originId = lodgingId == null ? JEJU_AIRPORT.placeId() : lodgingId;
        var ids = new LinkedHashSet<Long>();
        ids.add(originId);
        ids.addAll(candidatePlaceIds);
        if (ids.size() == 1) {
            return Optional.of(new Matrix(originId, Map.of(), false));
        }

        var databaseIds = ids.stream().filter(id -> id != JEJU_AIRPORT.placeId()).toList();
        // 원본 카드가 바뀐 뒤에도 후보에 저장된 장소 ID로 조회해야 한다.
        var coordinates = new HashMap<Long, Coordinates>();
        for (var point : places.findCoordinates(databaseIds)) {
            coordinates.put(point.placeId(), point);
        }
        if (lodgingId == null) {
            coordinates.put(originId, JEJU_AIRPORT);
        }
        if (!coordinates.keySet().containsAll(ids)) {
            return Optional.empty();
        }
        String points = ids.stream().map(coordinates::get)
                .map(point -> point.longitude().toPlainString() + "," + point.latitude().toPlainString())
                .collect(Collectors.joining(";"));

        JsonNode response;
        try {
            response = client.get().uri(builder -> builder.path("/table/v1/driving/").path(points)
                    .queryParam("annotations", "duration").queryParam("skip_waypoints", true).build())
                    .retrieve().body(JsonNode.class);
        } catch (RestClientException exception) {
            return Optional.empty();
        }
        if (response == null || !"Ok".equals(response.path("code").asText())) {
            return Optional.empty();
        }
        return toMatrix(originId, List.copyOf(ids), response.path("durations"));
    }

    /** 일정이 OSRM 소요시간보다 짧게 잡히지 않도록 초를 분으로 올림한다. */
    private static Optional<Matrix> toMatrix(long originId, List<Long> ids, JsonNode durations) {
        int size = ids.size();
        if (!durations.isArray() || durations.size() != size) {
            return Optional.empty();
        }
        var minutes = new HashMap<Long, Map<Long, Integer>>();
        for (int row = 0; row < size; row++) {
            var cells = durations.get(row);
            if (!cells.isArray() || cells.size() != size) {
                return Optional.empty();
            }
            var destinations = new HashMap<Long, Integer>();
            for (int column = 0; column < size; column++) {
                var cell = cells.get(column);
                double seconds = cell.asDouble(Double.NaN);
                if (!cell.isNumber() || !Double.isFinite(seconds) || seconds < 0 || seconds > 86_400) {
                    return Optional.empty();
                }
                destinations.put(ids.get(column), (int) Math.ceil(seconds / 60));
            }
            minutes.put(ids.get(row), Map.copyOf(destinations));
        }
        return Optional.of(new Matrix(originId, Map.copyOf(minutes), false));
    }
}
