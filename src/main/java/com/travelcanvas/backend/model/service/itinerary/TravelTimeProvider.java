package com.travelcanvas.backend.model.service.itinerary;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 일정 계산에 필요한 출발지와 장소 간 방향별 이동시간(분)을 받는다. */
public interface TravelTimeProvider {
    /** 숙소가 없으면 제주공항을 출발지로 사용한다. 근사값도 구할 수 없으면 빈 결과를 반환한다. */
    Optional<Matrix> resolve(Long lodgingId, List<Long> candidatePlaceIds);

    record Matrix(long originId, Map<Long, Map<Long, Integer>> minutes, boolean approximate) {
    }
}
