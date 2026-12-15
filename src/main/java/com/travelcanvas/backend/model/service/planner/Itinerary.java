package com.travelcanvas.backend.model.service.planner;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public record Itinerary(List<Day> days, List<Exclusion> exclusions, Score score) {
    public Itinerary {
        days = List.copyOf(days);
        exclusions = List.copyOf(exclusions);
    }

    public record Day(LocalDate date, List<Stop> stops, int returnTravelMin) {
        public Day {
            stops = List.copyOf(stops);
        }
    }

    public record Stop(long cardId, LocalTime arriveAt, LocalTime departAt, int travelMin) {
    }

    public enum Reason {
        NO_LOCATION, CLOSED, WINDOW_CONFLICT, NO_TIME
    }

    public record Exclusion(long cardId, Reason reasonCode) {
    }

    public record Score(long hard, long medium, long soft) {
    }
}
