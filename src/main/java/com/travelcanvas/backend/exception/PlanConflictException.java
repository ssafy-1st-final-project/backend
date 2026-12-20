package com.travelcanvas.backend.exception;

import java.util.List;

/** 동시에 적용할 수 없는 방문 조건 ID만 노출한다. */
public final class PlanConflictException extends RuntimeException {
    private final List<Long> constraintIds;

    public PlanConflictException(List<Long> constraintIds) {
        super("함께 지킬 수 없는 방문 조건이 있습니다.");
        this.constraintIds = constraintIds.stream().distinct().sorted().toList();
    }

    public List<Long> constraintIds() {
        return constraintIds;
    }
}
