package com.travelcanvas.backend.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
public final class ConstraintException extends RuntimeException {
    private final Reason reason;

    public ConstraintException(Reason reason) {
        this(reason, reason.message);
    }

    public ConstraintException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    @RequiredArgsConstructor
    public enum Reason {
        INVALID_CANDIDATE("같은 보드에서 숙소를 제외한 카드를 중복 없이 한 장 이상 선택해 주세요."),
        VALIDATION("수정할 조건의 값과 입력 형식을 확인해 주세요."),
        NOT_FOUND("보드, 후보 묶음 또는 조건을 찾을 수 없습니다."),
        BOARD_FORBIDDEN("보드 참여자만 후보와 조건을 관리할 수 있습니다."),
        ITINERARY_STALE("계산 중 일정 입력이 바뀌었습니다. 현재 조건을 확인하고 다시 계산해 주세요."),
        CANDIDATE_SET_STALE("후보나 조건이 변경됐습니다. 후보를 확인하고 다시 해석해 주세요.");

        private final String message;
    }
}
