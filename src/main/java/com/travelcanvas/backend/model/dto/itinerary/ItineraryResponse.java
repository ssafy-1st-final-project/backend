package com.travelcanvas.backend.model.dto.itinerary;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Builder;

@Builder(toBuilder = true)
public record ItineraryResponse(long itineraryId, String status, boolean approximateTravel,
                                List<Long> unverifiedHoursCardIds, Score score, List<Day> days,
                                List<Exclusion> exclusions) {
    @Builder
    public record Score(long hard, long medium, long soft) {
    }

    @Builder
    public record Day(int dayNo, LocalDate date, List<Stop> stops, int returnTravelMin) {
    }

    @Builder
    public record CardSnapshot(String displayName, String category, String placeName) {
        @Override
        public String toString() {
            return "CardSnapshot";
        }

        public static class CardSnapshotBuilder {
            @Override
            public String toString() {
                return "CardSnapshotBuilder";
            }
        }
    }

    @Builder
    public record Stop(long cardId, CardSnapshot cardSnapshot, @JsonFormat(pattern = "HH:mm") LocalTime arriveAt,
                       @JsonFormat(pattern = "HH:mm") LocalTime departAt, int travelMin) {
    }

    @Builder
    public record Exclusion(long cardId, CardSnapshot cardSnapshot, String reasonCode, String text) {
    }
}
