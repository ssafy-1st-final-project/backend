package com.travelcanvas.backend.model.service.constraint;

import java.time.Duration;
import java.util.List;

import com.travelcanvas.backend.model.dao.ConstraintMapper.Candidate;
import com.travelcanvas.backend.model.service.ai.AiModel;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.ai.StructuredChatClient;

public interface ConstraintModel extends AiModel {
    static ConstraintModel openAi(String key, String baseUrl, AiProvider provider, ConstraintPrompt prompt) {
        var client = new StructuredChatClient(key, baseUrl, provider, prompt.schema, ConstraintPrompt.MAX_OUTPUT,
                Duration.ofSeconds(30));
        var legacy = new StructuredChatClient(key, baseUrl, provider, prompt.legacySchema, ConstraintPrompt.MAX_OUTPUT,
                Duration.ofSeconds(30));
        return new ConstraintModel() {
            @Override
            public String name() {
                return client.getModel();
            }

            @Override
            public Answer call(String system, String input) {
                return (ConstraintPrompt.legacy(system) ? legacy : client).call(system, input);
            }
        };
    }

    /** 위치 있는 후보만 요청과 응답 검증에 쓴다. 설명이 없어도 다른 카드의 방문 순서에 필요할 수 있다. */
    static List<Input> inputs(List<Candidate> candidates) {
        return candidates.stream().filter(card -> card.placeId() != null).map(Input::from).toList();
    }

    /** 외부 모델에 전달하는 카드 필드를 제한한다. */
    record Input(long cardId, String category, String nameDesc, String placeName) {
        public static Input from(Candidate card) {
            return new Input(card.cardId(), card.category(), card.nameDesc(), card.placeName());
        }

        public boolean hasText() {
            return nameDesc != null && !nameDesc.isBlank();
        }

        @Override
        public String toString() {
            return "Input[cardId=" + cardId + "]";
        }
    }
}
