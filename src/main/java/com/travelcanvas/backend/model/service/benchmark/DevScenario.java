package com.travelcanvas.backend.model.service.benchmark;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Source;
import tools.jackson.databind.JsonNode;

/** 정리와 일정이 같은 카드에서 출발한다. 후보 목록은 정리 결과와 무관하게 고정한다. */
public record DevScenario(String id, String title, int members, Trip trip, Map<LocalDate, Weather> weather,
                          Map<Long, Text> texts, JsonNode fixedResponse, JsonNode fixedPlan, List<Card> cards,
                          JsonNode fixedArrangement) {
    public record Text(String nameDesc, String placeName) {
    }

    record CardInput(long cardId, String category, String nameDesc, Long placeId, String placeName,
                     String address, String lclsCode, String contentTypeId) {
        Card card() {
            return new Card(cardId, category, nameDesc, placeId, placeName, address,
                    lclsCode, contentTypeId, 0, 0, 1);
        }
    }

    record Input(String id, String title, Source dataOrigin, int members, Trip trip, Map<LocalDate, Weather> weather,
                 List<CardInput> cards, JsonNode fixedResponse, JsonNode fixedPlan, JsonNode fixedArrangement) {
        DevScenario scenario() {
            if (dataOrigin != Source.TEAM_SYNTHETIC) {
                throw new IllegalArgumentException("DEV 입력은 팀 합성 자료만 허용합니다.");
            }
            var mapped = cards.stream().map(CardInput::card).toList();
            var byId = mapped.stream().collect(Collectors.toMap(Card::cardId, card -> card));
            var texts = trip.candidates().stream().map(candidate -> byId.get(candidate.cardId()))
                    .collect(Collectors.toUnmodifiableMap(Card::cardId, card ->
                            new Text(card.nameDesc(), card.placeName())));
            return new DevScenario(id, title, members, trip, Map.copyOf(weather), texts,
                    fixedResponse, fixedPlan, mapped, fixedArrangement);
        }
    }
}
