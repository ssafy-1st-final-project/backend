package com.travelcanvas.backend.model.dao;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface TravelTimeCacheMapper {

    List<CachedLeg> find(@Param("profile") String profile, @Param("placeIds") List<Long> placeIds);

    void upsert(@Param("profile") String profile, @Param("fetchedAt") LocalDateTime fetchedAt,
                @Param("legs") List<CachedLeg> legs);

    record CachedLeg(long originPlaceId, long destPlaceId, int durationSec) {
    }
}
