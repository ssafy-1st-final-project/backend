package com.travelcanvas.backend.model.service.ai;

public interface AiModel {
    record Answer(String json, int inputTokens, int outputTokens) {
        @Override
        public String toString() {
            return "Answer[inputTokens=" + inputTokens + ", outputTokens=" + outputTokens + "]";
        }
    }

    String name();

    Answer call(String system, String input);
}
