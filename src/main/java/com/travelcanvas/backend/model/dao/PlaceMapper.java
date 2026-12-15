package com.travelcanvas.backend.model.dao;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface PlaceMapper {

    List<Place> searchActive(@Param("keyword") String keyword, @Param("contentTypeId") String contentTypeId,
                             @Param("limit") int limit);

    record Place(long placeId, String name, String address) {
    }
}
