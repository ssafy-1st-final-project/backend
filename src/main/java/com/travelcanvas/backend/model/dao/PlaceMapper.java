package com.travelcanvas.backend.model.dao;

import java.math.BigDecimal;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import tools.jackson.databind.JsonNode;

@Mapper
public interface PlaceMapper {

    List<Place> searchActive(@Param("keyword") String keyword, @Param("contentTypeId") String contentTypeId,
                             @Param("limit") int limit);

    List<Coordinates> findCoordinates(@Param("placeIds") List<Long> placeIds);

    Coordinates findJejuAirport();

    void upsertTourPlace(@Param("place") TourPlace place, @Param("openingHoursJson") String openingHoursJson);

    record Place(long placeId, String name, String address, String openingHoursRaw, String openingHoursJson) {
    }

    record Coordinates(long placeId, BigDecimal longitude, BigDecimal latitude) {
    }

    record TourPlace(String externalId, String name, String address, String classification, String contentTypeId,
                     BigDecimal latitude, BigDecimal longitude, String openingHoursRaw, JsonNode openingHours) {
    }
}
