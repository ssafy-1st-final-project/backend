package com.travelcanvas.backend.model.service.eval;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.service.arrange.ArrangementReplay;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

record ArrangementDataset(String dataOrigin, List<Scenario> scenarios) {
    private static final Set<String> CATEGORIES = Set.of("관광지", "음식·카페", "체험", "쇼핑", "숙소", "기타");

    record Place(long placeId, String name, String address, String lclsCode, String contentTypeId) {
    }

    record Input(long cardId, String category, String nameDesc, Place place) {
        boolean valid() {
            return cardId > 0 && category != null && CATEGORIES.contains(category)
                    && (place == null || place.placeId() > 0)
                    && (nameDesc == null || nameDesc.codePointCount(0, nameDesc.length()) <= 500);
        }

        Card toCard() {
            return new Card(cardId, category, nameDesc, place == null ? null : place.placeId(),
                    place == null ? null : place.name(), place == null ? null : place.address(),
                    place == null ? null : place.lclsCode(), place == null ? null : place.contentTypeId(), 0, 0, 1);
        }
    }

    record Label(long cardId, String region, String theme) {
    }

    record Scenario(String id, List<Input> cards, List<Label> answers, JsonNode fixedResponse) {
        /** 카드와 정답의 순서가 달라도 ID로 정확히 한 번씩 대응해야 한다. */
        void validate(ArrangementReplay replay, boolean needsReply) {
            if (cards == null || cards.isEmpty() || answers == null
                    || (needsReply && (fixedResponse == null || !fixedResponse.isObject()))) {
                throw new IllegalArgumentException("카드·정답 또는 G1 고정 응답 누락 " + id);
            }
            var remaining = new HashSet<Long>();
            for (var card : cards) {
                if (card == null || !card.valid() || !remaining.add(card.cardId())) {
                    throw new IllegalArgumentException("평가 카드 형식 오류 " + id);
                }
            }
            for (var answer : answers) {
                if (answer == null || !remaining.remove(answer.cardId())
                        || !replay.validAnswer("REGION", answer.region())
                        || !replay.validAnswer("THEME", answer.theme())) {
                    throw new IllegalArgumentException("카드와 정답 라벨 불일치 " + id);
                }
            }
            if (!remaining.isEmpty()) {
                throw new IllegalArgumentException("카드 정답 누락 " + id);
            }
        }
    }

    /** 출처와 선택 범위를 확인한 뒤에만 트레이스를 시작한다. */
    static List<Scenario> select(JsonMapper json, String raw, Set<String> selected) {
        ArrangementDataset dataset;
        try {
            dataset = json.treeToValue(json.readTree(raw), ArrangementDataset.class);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("카드 평가 JSON 형식을 확인하세요.");
        }
        if (dataset == null || !AiTracing.Source.TEAM_SYNTHETIC.name().equals(dataset.dataOrigin())
                || dataset.scenarios() == null || dataset.scenarios().isEmpty()) {
            throw new IllegalArgumentException("팀 합성 자료로만 시험할 수 있습니다.");
        }
        var ids = new HashSet<String>();
        for (var item : dataset.scenarios()) {
            if (item == null || !ids.add(item.id())) {
                throw new IllegalArgumentException("시나리오 누락 또는 중복입니다.");
            }
            PlanEvaluation.Options.checkId(item.id());
        }
        if (!ids.containsAll(selected)) {
            throw new IllegalArgumentException("선택한 시나리오를 찾을 수 없습니다.");
        }
        return dataset.scenarios().stream().filter(s -> selected.isEmpty() || selected.contains(s.id())).toList();
    }
}
