package com.travelcanvas.backend.model.service.constraint;

import com.travelcanvas.backend.model.service.ai.AiModel;
import com.travelcanvas.backend.model.service.ai.StructuredChatClient;
import tools.jackson.databind.json.JsonMapper;

public interface ConstraintModel extends AiModel {
    static ConstraintModel stub(JsonMapper json) {
        return new StubConstraintModel(json);
    }

    static ConstraintModel openAi(String key, String baseUrl, ConstraintPrompt prompt) {
        var client = new StructuredChatClient(key, baseUrl, prompt.schema, ConstraintPrompt.MAX_OUTPUT);
        return new ConstraintModel() {
            @Override
            public String name() {
                return StructuredChatClient.MODEL;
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
