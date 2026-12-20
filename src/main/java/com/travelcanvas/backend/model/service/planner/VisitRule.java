package com.travelcanvas.backend.model.service.planner;

import java.time.LocalTime;

import com.travelcanvas.backend.model.service.planner.Trip.Window;

/** 검증된 활성 조건의 타입과 값만 담는다. 근거 원문과 JSON은 입력 변환 단계에서 제거한다. */
public sealed interface VisitRule {
    long constraintId();

    long cardId();

    enum Preference {
        MUST_VISIT, NICE_TO_HAVE, AVOID
    }

    enum Weather {
        RAIN, CLEAR
    }

    record Priority(long constraintId, long cardId, Preference preference) implements VisitRule {
    }

    record DayPin(long constraintId, long cardId, int day) implements VisitRule {
    }

    record WeatherRequirement(long constraintId, long cardId, Weather weather) implements VisitRule {
    }

    record Stay(long constraintId, long cardId, int minutes) implements VisitRule {
    }

    record Order(long constraintId, long cardId, long afterCardId) implements VisitRule {
    }

    sealed interface Timed extends VisitRule {
        Window window();
    }

    record TimeWindow(long constraintId, long cardId, Window window) implements Timed {
    }

    enum Meal {
        BREAKFAST(7, 10), LUNCH(11, 14), DINNER(17, 21);

        private final Window window;

        Meal(int startHour, int endHour) {
            window = new Window(LocalTime.of(startHour, 0), LocalTime.of(endHour, 0));
        }
    }

    record MealSlot(long constraintId, long cardId, Meal meal) implements Timed {
        @Override
        public Window window() {
            return meal.window;
        }
    }
}
