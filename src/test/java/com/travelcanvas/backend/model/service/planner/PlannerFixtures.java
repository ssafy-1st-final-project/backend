package com.travelcanvas.backend.model.service.planner;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.planner.Trip.Candidate;
import com.travelcanvas.backend.model.service.planner.Trip.Window;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

public final class PlannerFixtures {
    private PlannerFixtures() {
    }

    public static Trip fixture() throws IOException {
        var resource = new ClassPathResource("planner/a0-jeju.json");
        return JsonMapper.builder().build().readValue(resource.getContentAsByteArray(), Trip.class);
    }

    public static Trip singleVisit(int back) {
        var date = LocalDate.of(2027, 1, 15);
        var activity = new Window(LocalTime.of(9, 0), LocalTime.of(10, 30));
        var card = new Candidate(101, "관광지", 2L, Map.of(date, List.of(activity)));
        return new Trip(date, 1, activity, 1, List.of(card), Map.of(1L, Map.of(2L, 10), 2L, Map.of(1L, back)));
    }

    /** 12번 출발부터 6번 방문까지 95분이 있고 13번 경유에는 이동 32분과 체류 60분이 필요하다. */
    public static Trip waitingGap() {
        var date = LocalDate.of(2027, 1, 16);
        var activity = new Window(LocalTime.of(9, 0), LocalTime.of(14, 0));
        var first = new Candidate(12, "관광지", 12L, Map.of(date, List.of(activity)));
        var next = new Candidate(6, "관광지", 6L, Map.of(date, List.of(
                new Window(LocalTime.of(12, 15), LocalTime.of(13, 15)))));
        var skipped = new Candidate(13, "관광지", 13L, Map.of(date, List.of(
                new Window(LocalTime.of(10, 30), LocalTime.of(13, 30)))));
        return new Trip(date, 1, activity, 1, List.of(first, next, skipped), Map.of(
                1L, Map.of(12L, 40, 6L, 22, 13L, 43),
                12L, Map.of(1L, 40, 6L, 22, 13L, 7),
                6L, Map.of(1L, 22, 12L, 22, 13L, 25),
                13L, Map.of(1L, 43, 12L, 7, 6L, 25)));
    }
}
