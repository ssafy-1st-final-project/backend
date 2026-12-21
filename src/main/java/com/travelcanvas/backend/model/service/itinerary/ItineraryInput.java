package com.travelcanvas.backend.model.service.itinerary;

import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.travelcanvas.backend.exception.ConstraintException;
import com.travelcanvas.backend.exception.ConstraintException.Reason;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Candidate;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Item;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Selection;
import com.travelcanvas.backend.model.dao.ItineraryMapper.Forecast;
import com.travelcanvas.backend.model.dao.ItineraryMapper.Place;
import com.travelcanvas.backend.model.service.constraint.CategoryRules;
import com.travelcanvas.backend.model.service.itinerary.TravelTimeProvider.Matrix;
import com.travelcanvas.backend.model.service.planner.PlanningInput;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import tools.jackson.databind.json.JsonMapper;

/** 비교 대상에서 캔버스 좌표와 이미지 경로를 제외한다. */
record ItineraryInput(Selection selection, LocalTime dayStart, LocalTime dayEnd, Long lodgingId,
                      List<Candidate> cards, List<Item> conditions,
                      List<Place> places, List<Forecast> forecasts) {
    private static final int MAX_CELLS = 100_000;

    record Prepared(PlanningInput input, List<Long> unverified) {
    }

    void validate() {
        if (!selection.hasCurrentConditions() || cards.isEmpty()
                || cards.stream().anyMatch(CategoryRules::ineligible)) {
            throw new ConstraintException(Reason.CANDIDATE_SET_STALE);
        }
        // 숙소 미지정 시 출발지인 공항은 장소 조회 결과에 포함되지 않는다.
        long points = places.size() + (lodgingId == null ? 1 : 0);
        if (points * points + (long) dayCount() * (cards.size() + 1) > MAX_CELLS) {
            throw new ConstraintException(Reason.VALIDATION, "계산 규모가 너무 큽니다. 후보 수나 여행 기간을 줄여 주세요.");
        }
    }

    private int dayCount() {
        return Math.toIntExact(ChronoUnit.DAYS.between(selection.startDate(), selection.endDate()) + 1);
    }

    /** 해석 시점의 현재 조건 중 사용자가 활성화한 항목만 전달한다. */
    Prepared prepare(JsonMapper json, Matrix travel) {
        // 카테고리 기본값은 Candidate.duration()에서 적용한다. 해석하거나 직접 지정한 체류는 충돌 조건이다.
        var rules = conditions.stream().filter(item -> item.enabled() && !"UNSUPPORTED".equals(item.type()))
                .filter(item -> !item.isCategoryDuration())
                .map(item -> VisitRuleMapper.from(item.constraintId(), item.cardId(), item.type(),
                        json.readTree(item.paramsJson())))
                .toList();
        var weather = forecasts.stream().collect(Collectors.toUnmodifiableMap(Forecast::date,
                forecast -> Weather.valueOf(forecast.weather())));
        var hours = new HashMap<Long, OpeningHours>();
        places.forEach(p -> hours.put(p.placeId(), OpeningHours.read(json, p.hoursJson(),
                selection.startDate(), dayCount())));
        var unverified = new ArrayList<Long>();
        var candidates = new ArrayList<Trip.Candidate>();
        for (var card : cards) {
            var opening = hours.get(card.placeId());
            if (opening != null && opening.unverified()) {
                unverified.add(card.cardId());
            }
            candidates.add(new Trip.Candidate(card.cardId(), card.category(), card.placeId(),
                    opening == null ? Map.of() : opening.hours()));
        }
        var trip = new Trip(selection.startDate(), dayCount(), activity(), travel.originId(), candidates,
                travel.minutes());
        return new Prepared(new PlanningInput(trip, rules, weather), List.copyOf(unverified));
    }

    /** 활동 구간 안에 온전히 들어가는 분만 허용한다. 23:59:01 이후 시작해도 다음 날로 넘기지 않는다. */
    private Trip.Window activity() {
        int start = Math.ceilDiv(dayStart.toSecondOfDay(), 60);
        int end = dayEnd.toSecondOfDay() / 60;
        return new Trip.Window(LocalTime.ofSecondOfDay(Math.min(start, end) * 60L), LocalTime.ofSecondOfDay(end * 60L));
    }
}
