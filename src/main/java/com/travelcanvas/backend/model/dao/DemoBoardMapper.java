package com.travelcanvas.backend.model.dao;

import com.travelcanvas.backend.model.dao.PlaceMapper.TourPlace;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface DemoBoardMapper {
    boolean loginIdExists(@Param("loginId") String loginId);

    void insertDeveloper(NewDeveloper account);

    Long findPlaceId(@Param("externalId") String externalId);

    void insertPlace(@Param("place") TourPlace place, @Param("hours") String hours);

    @Getter
    @RequiredArgsConstructor
    class NewDeveloper {
        private final String loginId;
        private final String passwordHash;
        private long userId;
    }
}
