package com.travelcanvas.backend.model.service.arrange;

import java.util.List;

import com.travelcanvas.backend.model.service.ai.AiModel;

interface ArrangementModel extends AiModel {
    record Input(long cardId, String category, String nameDesc, List<String> axes) {
        @Override
        public String toString() {
            return "Input[cardId=" + cardId + "]";
        }
    }
}
