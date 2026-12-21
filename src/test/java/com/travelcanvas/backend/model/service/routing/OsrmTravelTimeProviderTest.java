package com.travelcanvas.backend.model.service.routing;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import com.travelcanvas.backend.model.dao.PlaceMapper;
import com.travelcanvas.backend.model.dao.PlaceMapper.Coordinates;
import com.travelcanvas.backend.model.dao.TravelTimeCacheMapper.CachedLeg;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OsrmTravelTimeProviderTest {

    private final PlaceMapper places = mock(PlaceMapper.class);
    private final TravelTimeCache cache = mock(TravelTimeCache.class);
    private final AtomicReference<URI> request = new AtomicReference<>();
    private HttpServer server;

    @BeforeEach
    void useAirport() {
        when(places.findJejuAirport()).thenReturn(point(4, "126.492630", "33.506310"));
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void usesAirportAndKeepsBothTravelDirections() throws IOException {
        when(places.findCoordinates(List.of(8L, 5L)))
                .thenReturn(List.of(point(5, "126.520000", "33.510000"), point(8, "126.490000", "33.470000")));
        var provider = provider(200, """
                {"code":"Ok","durations":[[0,61.5,120],[59,0,181],[60,121,0]]}
                """);

        var matrix = provider.resolve(null, List.of(8L, 5L, 8L)).orElseThrow();

        assertThat(request.get().getPath())
                .isEqualTo("/table/v1/driving/126.492630,33.506310;126.490000,33.470000;126.520000,33.510000");
        assertThat(request.get().getQuery()).isEqualTo("annotations=duration&skip_waypoints=true");
        assertThat(matrix.originId()).isEqualTo(4L);
        assertThat(matrix.approximate()).isFalse();
        assertThat(matrix.minutes()).isEqualTo(Map.of(
                4L, Map.of(4L, 0, 8L, 2, 5L, 2),
                8L, Map.of(4L, 1, 8L, 0, 5L, 4),
                5L, Map.of(4L, 1, 8L, 3, 5L, 0)));
        verify(cache).store(argThat(legs -> legs.size() == 6 && legs.contains(new CachedLeg(4, 8, 62))
                && legs.contains(new CachedLeg(8, 4, 59))), any());
    }

    @Test
    void usesTheSelectedLodgingAsTheFirstPointEvenWhenItIsAlsoACandidate() throws IOException {
        when(places.findCoordinates(List.of(10L, 8L)))
                .thenReturn(List.of(point(8, "126.490000", "33.470000"), point(10, "126.500000", "33.490000")));
        var provider = provider(200, "{\"code\":\"Ok\",\"durations\":[[0,60],[120,0]]}");

        var matrix = provider.resolve(10L, List.of(8L, 10L)).orElseThrow();

        assertThat(request.get().getPath()).isEqualTo("/table/v1/driving/126.500000,33.490000;126.490000,33.470000");
        assertThat(matrix.originId()).isEqualTo(10L);
        assertThat(matrix.minutes().get(10L).get(8L)).isEqualTo(1);
        assertThat(matrix.minutes().get(8L).get(10L)).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"code\":\"NoTable\"}",
            "{\"code\":\"Ok\",\"durations\":[[0,60]]}",
            "{\"code\":\"Ok\",\"durations\":[[0,60],[-1,0]]}"
    })
    void approximatesForAnInvalidTable(String response) throws IOException {
        when(places.findCoordinates(List.of(8L))).thenReturn(List.of(point(8, "126.490000", "33.470000")));

        var matrix = provider(200, response).resolve(null, List.of(8L)).orElseThrow();

        assertThat(matrix.approximate()).isTrue();
        assertThat(matrix.minutes().get(4L).get(8L)).isEqualTo(9);
        assertThat(matrix.minutes().get(8L).get(4L)).isEqualTo(9);
        verify(cache).find(List.of(4L, 8L));
    }

    @Test
    void keepsTheCachedDirectionsWithoutMarkingThemApproximateOnHttpFailure() throws IOException {
        when(places.findCoordinates(List.of(8L))).thenReturn(List.of(point(8, "126.490000", "33.470000")));
        when(cache.find(List.of(4L, 8L))).thenReturn(List.of(new CachedLeg(4, 8, 61), new CachedLeg(8, 4, 60)));

        var matrix = provider(503, "{}").resolve(null, List.of(8L)).orElseThrow();

        assertThat(matrix.approximate()).isFalse();
        assertThat(matrix.minutes().get(4L).get(8L)).isEqualTo(2);
        assertThat(matrix.minutes().get(8L).get(4L)).isEqualTo(1);
    }

    @Test
    void estimatesOnlyTheMissingDirectionAndKeepsTheCachedDirection() throws IOException {
        when(places.findCoordinates(List.of(8L))).thenReturn(List.of(point(8, "126.490000", "33.470000")));
        when(cache.find(List.of(4L, 8L))).thenReturn(List.of(new CachedLeg(4, 8, 61)));

        var matrix = provider(503, "{}").resolve(null, List.of(8L)).orElseThrow();

        assertThat(matrix.approximate()).isTrue();
        assertThat(matrix.minutes().get(4L).get(8L)).isEqualTo(2);
        assertThat(matrix.minutes().get(8L).get(4L)).isEqualTo(9);
    }

    @Test
    void cachesReachableDirectionsFromAnOtherwiseIncompleteOsrmTable() throws IOException {
        when(places.findCoordinates(List.of(8L))).thenReturn(List.of(point(8, "126.490000", "33.470000")));
        var provider = provider(200, "{\"code\":\"Ok\",\"durations\":[[0,61],[null,0]]}");

        var matrix = provider.resolve(null, List.of(8L)).orElseThrow();

        assertThat(matrix.approximate()).isTrue();
        assertThat(matrix.minutes().get(4L).get(8L)).isEqualTo(2);
        assertThat(matrix.minutes().get(8L).get(4L)).isEqualTo(9);
        verify(cache).store(argThat(legs -> legs.equals(List.of(new CachedLeg(4, 8, 61)))), any());
    }

    @Test
    void returnsNoMatrixWhenCoordinatesAreMissing() throws IOException {
        var provider = provider(503, "{}");

        assertThat(provider.resolve(null, List.of(9L))).isEmpty();
        assertThat(request.get()).isNull();
        verifyNoInteractions(cache);
    }

    private OsrmTravelTimeProvider provider(int status, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            request.set(exchange.getRequestURI());
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var stream = exchange.getResponseBody()) {
                stream.write(bytes);
            }
        });
        server.start();
        return new OsrmTravelTimeProvider(places, cache, "http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static Coordinates point(long id, String longitude, String latitude) {
        return new Coordinates(id, new BigDecimal(longitude), new BigDecimal(latitude));
    }
}
