package com.travelcanvas.backend.model.service.planner;

/** 이동 1분을 1점으로 두고, 방문지를 줄여서 분산 점수를 높일 수 없도록 한다. */
public final class DayBalance {
    private static final int EMPTY_DAY_COST = 30;

    private DayBalance() {
    }

    /** 같은 활동량을 더해도 이미 바쁜 날일수록 벌점이 커진다. 영업 시작을 기다린 시간은 제외한다. */
    public static long loadPenalty(Trip trip, long activeMinutes) {
        if (trip.dayCount() == 1) {
            return 0;
        }
        int window = trip.activity().endMinute() - trip.activity().startMinute();
        return activeMinutes * activeMinutes / Math.max(1, window);
    }

    /** 방문 수보다 여행 일수가 많아 불가피하게 비는 날은 세지 않는다. */
    public static long emptyPenalty(Trip trip, int visits, int usedDays) {
        int emptyDays = Math.max(0, Math.min(visits, trip.dayCount()) - usedDays);
        return (long) EMPTY_DAY_COST * emptyDays;
    }

    /** 실행 가능한 일정에서 하루 이동은 활동시간 이내이고, 활동량 벌점과 빈 날 벌점은 겹치지 않는다. */
    public static long skipPenalty(Trip trip) {
        int window = trip.activity().endMinute() - trip.activity().startMinute();
        int balanceLimit = trip.dayCount() == 1 ? 0 : Math.max(window, EMPTY_DAY_COST);
        return (long) trip.dayCount() * (window + balanceLimit) + 1;
    }
}
