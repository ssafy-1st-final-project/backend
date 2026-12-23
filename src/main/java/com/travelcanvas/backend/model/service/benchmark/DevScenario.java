package com.travelcanvas.backend.model.service.benchmark;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Candidate;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.planner.Trip;
import com.travelcanvas.backend.model.service.planner.VisitRule.Weather;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Source;
import tools.jackson.databind.JsonNode;

/** 팀 합성 여행에서 선택된 후보를 원래 순서로 유지한다. */
public record DevScenario(String id, String title, int members, Trip trip, Map<LocalDate, Weather> weather,
                          Map<Long, Text> texts, JsonNode fixedResponse, List<Card> cards) {
    /** 일정과 평가 상세에는 위치가 없는 후보도 원래 순서대로 남긴다. */
    public List<Candidate> candidates() {
        return trip.candidates().stream().map(card -> {
            var text = texts.get(card.cardId());
            return new Candidate(card.cardId(), card.category(), text.nameDesc(), card.placeId(), text.placeName());
        }).toList();
    }

    public List<ConstraintModel.Input> inputs() {
        return ConstraintModel.inputs(candidates());
    }

    public record Text(String nameDesc, String placeName) {
    }

    record CardInput(long cardId, String category, String nameDesc, Long placeId, String placeName,
                     String address, String lclsCode, String contentTypeId) {
        Card card() {
            return new Card(cardId, category, nameDesc, placeId, placeName, address,
                    lclsCode, contentTypeId, 0, 0, 1);
        }
    }

    @JsonIgnoreProperties({"fixedPlan", "fixedArrangement"})
    record Input(String id, String title, Source dataOrigin, int members, Trip trip, Map<LocalDate, Weather> weather,
                 List<CardInput> cards, JsonNode fixedResponse) {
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
                    fixedResponse, mapped);
        }
    }
}
