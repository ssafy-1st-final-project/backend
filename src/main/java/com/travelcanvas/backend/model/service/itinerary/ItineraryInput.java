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
import com.travelcanvas.backend.model.service.planner.VisitRule;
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
                .map(item -> rule(json, item)).toList();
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

    /** 이미 검증된 DB 조건을 한 번만 변환한다. 채점기와 솔버는 JSON 키에 의존하지 않는다. */
    private static VisitRule rule(JsonMapper json, Item item) {
        var params = json.readTree(item.paramsJson());
        long id = item.constraintId();
        long card = item.cardId();
        return switch (item.type()) {
            case "MUST_VISIT", "NICE_TO_HAVE", "AVOID" ->
                    new VisitRule.Priority(id, card, VisitRule.Preference.valueOf(item.type()));
            case "DAY_PIN" -> new VisitRule.DayPin(id, card, params.required("day").asInt());
            case "DURATION" -> new VisitRule.Stay(id, card, params.required("minutes").asInt());
            case "ORDER" -> new VisitRule.Order(id, card, params.required("afterCardId").asLong());
            case "WEATHER" ->
                    new VisitRule.WeatherRequirement(id, card, Weather.valueOf(params.required("weather").asString()));
            case "TIME_WINDOW" -> new VisitRule.TimeWindow(id, card, new Trip.Window(
                    LocalTime.parse(params.required("start").asString()),
                    LocalTime.parse(params.required("end").asString())));
            case "MEAL_SLOT" ->
                    new VisitRule.MealSlot(id, card, VisitRule.Meal.valueOf(params.required("slot").asString()));
            default -> throw new ConstraintException(Reason.VALIDATION);
        };
    }
}
