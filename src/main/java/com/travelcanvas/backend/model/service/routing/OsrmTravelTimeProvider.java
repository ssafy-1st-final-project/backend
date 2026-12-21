package com.travelcanvas.backend.model.service.routing;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dao.PlaceMapper;
import com.travelcanvas.backend.model.dao.PlaceMapper.Coordinates;
import com.travelcanvas.backend.model.dao.TravelTimeCacheMapper.CachedLeg;
import com.travelcanvas.backend.model.service.itinerary.TravelTimeProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

@Component
class OsrmTravelTimeProvider implements TravelTimeProvider {

    private static final int MAX_DURATION_SECONDS = 86_400;
    private static final double EARTH_RADIUS_KM = 6_371;
    private static final int APPROXIMATE_SPEED_KMH = 30;

    private final PlaceMapper places;
    private final TravelTimeCache cache;
    private final RestClient client;

    OsrmTravelTimeProvider(PlaceMapper places, TravelTimeCache cache,
                           @Value("${travel-canvas.routing.osrm-base-url}") String baseUrl) {
        this.places = places;
        this.cache = cache;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder().requestFactory(factory).baseUrl(baseUrl).build();
    }

    /** 구간별로 OSRM 실측값, 저장된 실측값, 직선거리 근사값 순서로 사용한다. */
    @Override
    public Optional<Matrix> resolve(Long lodgingId, List<Long> candidatePlaceIds) {
        var airport = lodgingId == null ? places.findJejuAirport() : null;
        if (lodgingId == null && airport == null) {
            return Optional.empty();
        }
        long originId = lodgingId == null ? airport.placeId() : lodgingId;
        var ids = new LinkedHashSet<Long>();
        ids.add(originId);
        ids.addAll(candidatePlaceIds);
        if (ids.size() == 1) {
            return Optional.of(new Matrix(originId, Map.of(), false));
        }

        var orderedIds = List.copyOf(ids);
        var databaseIds = ids.stream().filter(id -> airport == null || id != airport.placeId()).toList();
        // 원본 카드가 바뀐 뒤에도 후보에 저장된 장소 ID로 조회해야 한다.
        var coordinates = new HashMap<Long, Coordinates>();
        for (var point : places.findCoordinates(databaseIds)) {
            coordinates.put(point.placeId(), point);
        }
        if (airport != null) {
            coordinates.put(originId, airport);
        }
        if (!coordinates.keySet().containsAll(ids) || coordinates.values().stream().anyMatch(point ->
                Math.abs(point.latitude().doubleValue()) > 90 || Math.abs(point.longitude().doubleValue()) > 180)) {
            return Optional.empty();
        }

        var fetchedAt = LocalDateTime.now(ZoneOffset.UTC);
        var measured = readTable(orderedIds, coordinates);
        if (!measured.isEmpty()) {
            cache.store(measured, fetchedAt);
        }
        var durations = new HashMap<Leg, Integer>();
        if (measured.size() < ids.size() * (ids.size() - 1)) {
            remember(durations, cache.find(orderedIds));
        }
        remember(durations, measured);
        return toMatrix(originId, orderedIds, coordinates, durations);
    }

    /** 좌표 순서를 유지해 OSRM의 행과 열을 각각 출발지·도착지 ID에 대응시킨다. */
    private List<CachedLeg> readTable(List<Long> ids, Map<Long, Coordinates> coordinates) {
        String points = ids.stream().map(coordinates::get)
                .map(point -> point.longitude().toPlainString() + "," + point.latitude().toPlainString())
                .collect(Collectors.joining(";"));

        JsonNode response;
        try {
            response = client.get().uri(builder -> builder.path("/table/v1/driving/").path(points)
                    .queryParam("annotations", "duration").queryParam("skip_waypoints", true).build())
                    .retrieve().body(JsonNode.class);
        } catch (RestClientException exception) {
            return List.of();
        }
        if (response == null || !"Ok".equals(response.path("code").asText())) {
            return List.of();
        }
        return readDurations(ids, response.path("durations"));
    }

    private static List<CachedLeg> readDurations(List<Long> ids, JsonNode durations) {
        int size = ids.size();
        if (!durations.isArray() || durations.size() != size) {
            return List.of();
        }
        var legs = new ArrayList<CachedLeg>();
        for (int row = 0; row < size; row++) {
            var cells = durations.get(row);
            if (!cells.isArray() || cells.size() != size) {
                return List.of();
            }
            for (int column = 0; column < size; column++) {
                var cell = cells.get(column);
                if (row == column || cell.isNull()) {
                    continue;
                }
                double seconds = cell.asDouble(Double.NaN);
                if (!cell.isNumber() || !Double.isFinite(seconds) || seconds < 0 || seconds > MAX_DURATION_SECONDS) {
                    return List.of();
                }
                legs.add(new CachedLeg(ids.get(row), ids.get(column), (int) Math.ceil(seconds)));
            }
        }
        return legs;
    }

    private static void remember(Map<Leg, Integer> durations, List<CachedLeg> legs) {
        for (var leg : legs) {
            durations.put(new Leg(leg.originPlaceId(), leg.destPlaceId()), leg.durationSec());
        }
    }

    /** 실측값을 확보하지 못한 구간만 근사하고, 한 구간이라도 근사했으면 행렬에 표시한다. */
    private static Optional<Matrix> toMatrix(long originId, List<Long> ids, Map<Long, Coordinates> coordinates,
                                             Map<Leg, Integer> durations) {
        boolean approximate = false;
        var minutes = new HashMap<Long, Map<Long, Integer>>();
        for (long from : ids) {
            var destinations = new HashMap<Long, Integer>();
            for (long to : ids) {
                Integer seconds = from == to ? Integer.valueOf(0) : durations.get(new Leg(from, to));
                if (seconds == null) {
                    approximate = true;
                    seconds = approximateSeconds(coordinates.get(from), coordinates.get(to));
                }
                if (seconds < 0 || seconds > MAX_DURATION_SECONDS) {
                    return Optional.empty();
                }
                destinations.put(to, Math.ceilDiv(seconds, 60));
            }
            minutes.put(from, Map.copyOf(destinations));
        }
        return Optional.of(new Matrix(originId, Map.copyOf(minutes), approximate));
    }

    /** 구면 직선거리를 고정 평균 속도로 나눠 이동시간을 추정한다. */
    private static int approximateSeconds(Coordinates from, Coordinates to) {
        double fromLat = Math.toRadians(from.latitude().doubleValue());
        double toLat = Math.toRadians(to.latitude().doubleValue());
        double deltaLng = Math.toRadians(to.longitude().subtract(from.longitude()).doubleValue());
        double haversine = Math.pow(Math.sin((toLat - fromLat) / 2), 2)
                + Math.cos(fromLat) * Math.cos(toLat) * Math.pow(Math.sin(deltaLng / 2), 2);
        double distanceKm = 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(Math.min(1, haversine)));
        return (int) Math.ceil(distanceKm * 3600 / APPROXIMATE_SPEED_KMH);
    }

    private record Leg(long originPlaceId, long destPlaceId) {
    }
}
