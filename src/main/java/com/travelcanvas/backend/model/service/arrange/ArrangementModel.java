package com.travelcanvas.backend.model.service.arrange;

import java.util.List;

import com.travelcanvas.backend.model.service.ai.AiModel;

public interface ArrangementModel extends AiModel {
    static ArrangementModel openAi(String key, String baseUrl, ArrangementPrompt prompt) {
        return new OpenAiArrangementModel(key, baseUrl, prompt.schema);
    }

    record Input(long cardId, String category, String nameDesc, List<String> axes) {
        @Override
        public String toString() {
            return "Input[cardId=" + cardId + "]";
        }
    }
}
