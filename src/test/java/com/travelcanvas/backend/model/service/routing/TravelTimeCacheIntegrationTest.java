package com.travelcanvas.backend.model.service.routing;

import java.time.LocalDateTime;
import java.util.List;

import com.travelcanvas.backend.model.dao.PlaceMapper;
import com.travelcanvas.backend.model.dao.TravelTimeCacheMapper;
import com.travelcanvas.backend.model.dao.TravelTimeCacheMapper.CachedLeg;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles({"local", "test-db"})
@Transactional
class TravelTimeCacheIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlaceMapper places;
    @Autowired private TravelTimeCache cache;
    @Autowired private TravelTimeCacheMapper mapper;

    @Test
    void storesDirectionsAndProfilesIndependentlyAndKeepsTheNewerResult() {
        long airport = places.findJejuAirport().placeId();
        long stop = 8101L;
        jdbc.update("""
                INSERT INTO place (place_id, external_id, name, lat, lng)
                VALUES (?, 'cache-test', '검증 장소', 33.47, 126.49)
                """, stop);
        assertThat(places.searchActive("제주국제공항", "", 20)).isEmpty();
        var first = LocalDateTime.of(2026, 12, 21, 10, 0);
        var newer = first.plusSeconds(1);
        var ids = List.of(airport, stop);

        cache.store(List.of(new CachedLeg(airport, stop, 121), new CachedLeg(stop, airport, 119)), first);
        mapper.upsert("foot", first, List.of(new CachedLeg(airport, stop, 300)));
        cache.store(List.of(new CachedLeg(airport, stop, 61)), newer);
        cache.store(List.of(new CachedLeg(airport, stop, 20)), first);

        assertThat(cache.find(ids)).containsExactlyInAnyOrder(
                new CachedLeg(airport, stop, 61), new CachedLeg(stop, airport, 119));
        assertThat(mapper.find("foot", ids)).containsExactly(new CachedLeg(airport, stop, 300));
        assertThat(jdbc.queryForObject("""
                SELECT fetched_at FROM travel_time_cache
                WHERE origin_place_id = ? AND dest_place_id = ? AND profile = 'car'
                """, LocalDateTime.class, airport, stop)).isEqualTo(newer);
    }
}
