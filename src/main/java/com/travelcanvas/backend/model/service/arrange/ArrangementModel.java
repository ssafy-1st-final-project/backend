package com.travelcanvas.backend.model.service.arrange;

import java.util.List;

interface ArrangementModel {
    record Input(long cardId, String category, String nameDesc, List<String> axes) {
    }

    record Answer(String json, int inputTokens, int outputTokens) {
    }

    String name();

    Answer call(String system, String input);
}
