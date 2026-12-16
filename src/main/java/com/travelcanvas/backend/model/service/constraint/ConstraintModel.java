package com.travelcanvas.backend.model.service.constraint;

import com.travelcanvas.backend.model.service.ai.AiModel;

public interface ConstraintModel extends AiModel {
    /** 외부 모델에 전달하는 카드 필드를 제한한다. */
    record Input(long cardId, String category, String nameDesc, String placeName) {
        @Override
        public String toString() {
            return "Input[cardId=" + cardId + "]";
        }
    }
}
