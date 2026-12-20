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
        NO_LOCATION, CLOSED, WINDOW_CONFLICT, NO_TIME, WEATHER_UNKNOWN, WEATHER_MISMATCH, USER_AVOID;

        public String text() {
            return switch (this) {
                case NO_LOCATION -> "위치가 없어 계산에서 뺐습니다. 위치를 지정하고 다시 계산하세요.";
                case CLOSED -> "여행 기간 내내 쉬는 곳입니다.";
                case WINDOW_CONFLICT -> "영업시간과 방문 조건을 함께 지킬 수 있는 시간대가 없습니다.";
                case NO_TIME -> "현재 일정 사이에 이동과 방문에 필요한 시간이 부족합니다.";
                case WEATHER_UNKNOWN -> "방문 가능한 날짜의 날씨 정보가 부족해 조건을 확인할 수 없습니다.";
                case WEATHER_MISMATCH -> "방문 가능한 날짜 중 요청한 날씨에 맞는 날이 없습니다.";
                case USER_AVOID -> "제외하고 싶다는 의견을 반영했습니다.";
            };
        }
    }

    public record Exclusion(long cardId, Reason reasonCode) {
    }

    public record Score(long hard, long medium, long soft) {
    }
}
