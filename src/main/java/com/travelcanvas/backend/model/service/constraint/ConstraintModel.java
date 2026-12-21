package com.travelcanvas.backend.model.service.constraint;

import java.time.Duration;

import com.travelcanvas.backend.model.service.ai.AiModel;
import com.travelcanvas.backend.model.service.ai.StructuredChatClient;

public interface ConstraintModel extends AiModel {
    static ConstraintModel openAi(String key, String baseUrl, String model, ConstraintPrompt prompt) {
        var client = new StructuredChatClient(key, baseUrl, model, prompt.schema, ConstraintPrompt.MAX_OUTPUT,
                Duration.ofSeconds(30));
        return new ConstraintModel() {
            @Override
            public String name() {
                return client.getModel();
            }

            @Override
            public Answer call(String system, String input) {
                return client.call(system, input);
            }
        };
    }

    /** 외부 모델에 전달하는 카드 필드를 제한한다. */
    record Input(long cardId, String category, String nameDesc, String placeName) {
        @Override
        public String toString() {
            return "Input[cardId=" + cardId + "]";
        }
    }
}
