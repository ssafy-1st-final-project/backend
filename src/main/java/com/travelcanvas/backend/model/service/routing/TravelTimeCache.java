package com.travelcanvas.backend.model.service.routing;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

import com.travelcanvas.backend.model.dao.TravelTimeCacheMapper;
import com.travelcanvas.backend.model.dao.TravelTimeCacheMapper.CachedLeg;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class TravelTimeCache {

    private static final String PROFILE = "car";
    private static final int WRITE_BATCH_SIZE = 1_000;

    private final TravelTimeCacheMapper mapper;

    List<CachedLeg> find(List<Long> ids) {
        return mapper.find(PROFILE, ids);
    }

    /** OSRM 실측값을 기본 키 순서로 나눠 쓰고 한 트랜잭션에서 반영한다. */
    @Transactional
    public void store(List<CachedLeg> legs, LocalDateTime fetchedAt) {
        var ordered = legs.stream()
                .sorted(Comparator.comparingLong(CachedLeg::originPlaceId).thenComparingLong(CachedLeg::destPlaceId))
                .toList();
        for (int start = 0; start < ordered.size(); start += WRITE_BATCH_SIZE) {
            int end = Math.min(start + WRITE_BATCH_SIZE, ordered.size());
            mapper.upsert(PROFILE, fetchedAt, ordered.subList(start, end));
        }
    }
}
