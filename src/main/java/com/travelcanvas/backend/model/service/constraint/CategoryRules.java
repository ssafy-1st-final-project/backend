package com.travelcanvas.backend.model.service.constraint;

import java.util.Map;

import com.travelcanvas.backend.model.dao.ConstraintMapper.Candidate;

/** 일정 후보의 자격과 기본 체류시간(분). 기본값은 평가 전에 팀이 검토한다. */
public final class CategoryRules {
    private static final Map<String, Integer> MINUTES = Map.of(
            "관광지", 60, "음식·카페", 60, "체험", 90, "쇼핑", 45, "기타", 30);

    private CategoryRules() {
    }

    public static boolean ineligible(Candidate card) {
        return card.inactive() || "숙소".equals(card.category());
    }

    public static int stayMinutes(String category) {
        Integer minutes = MINUTES.get(category);
        if (minutes == null) {
            throw new IllegalArgumentException("일정 후보로 사용할 수 없는 카테고리입니다.");
        }
        return minutes;
    }
}
