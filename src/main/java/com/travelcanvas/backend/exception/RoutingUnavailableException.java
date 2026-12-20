package com.travelcanvas.backend.exception;

/** 출발지와 방문 후보 사이의 이동시간 행렬이 없거나 불완전하다. */
public final class RoutingUnavailableException extends IllegalArgumentException {
    public RoutingUnavailableException() {
        super("이동시간을 확인할 수 없습니다. 잠시 후 다시 계산해 주세요.");
    }
}
