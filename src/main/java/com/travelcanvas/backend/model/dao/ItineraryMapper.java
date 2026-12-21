package com.travelcanvas.backend.model.dao;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ItineraryMapper {
    Settings settings(@Param("setId") long setId);

    List<Place> places(@Param("setId") long setId, @Param("lodgingId") Long lodgingId);

    List<Forecast> forecasts(@Param("boardId") long boardId);

    void insertDraft(Draft draft);

    void insertDays(@Param("id") long id, @Param("days") List<Day> days);

    void insertStops(@Param("id") long id, @Param("rows") List<Stop> rows);

    void insertExclusions(@Param("id") long id, @Param("rows") List<Exclusion> rows);

    Long boardForItinerary(@Param("id") long id);

    String lockStatus(@Param("id") long id, @Param("boardId") long boardId);

    int confirmDraft(@Param("id") long id);

    List<Summary> confirmedHistory(@Param("boardId") long boardId);

    Confirmed confirmed(@Param("boardId") long boardId, @Param("id") long id);

    List<Day> days(@Param("id") long id);

    List<Stop> stops(@Param("id") long id);

    List<Exclusion> exclusions(@Param("id") long id);

    record Summary(long itineraryId, LocalDateTime confirmedAt, LocalDateTime createdAt,
                   long visitCount, long excludedCount) {
    }

    record Confirmed(long hard, long medium, long soft, boolean approximate, String unverifiedHours) {
    }

    record Settings(LocalTime dayStart, LocalTime dayEnd, Long lodgingId, String traceId, String spanId) {
    }

    record Place(long placeId, double lat, double lng, String hoursJson) {
    }

    record Forecast(LocalDate date, String weather) {
    }

    @Getter
    @RequiredArgsConstructor
    class Draft {
        @Setter private Long id;
        private final long setId;
        private final long hard;
        private final long medium;
        private final long soft;
        private final boolean approximate;
        private final String unverifiedHours;
    }

    record Day(int dayNo, LocalDate date, int returnTravelMin) {
    }

    record Stop(int dayNo, int seq, long cardId, String snapshot, LocalTime arrival, LocalTime departure, int travel) {
    }

    record Exclusion(long cardId, String snapshot, String reason, String text) {
    }
}
