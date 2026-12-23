package com.travelcanvas.backend.model.service.benchmark.plan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.travelcanvas.backend.exception.ConstraintException;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Item;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;
import com.travelcanvas.backend.model.service.benchmark.DevDataset;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanConditions.Rule;
import com.travelcanvas.backend.model.service.constraint.Condition;
import com.travelcanvas.backend.model.service.constraint.ConstraintValidator;
import com.travelcanvas.backend.model.service.eval.PlanScorer;
import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.Trip;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 이전 실행은 저장한 방문 순서와 시각만 사용한다. 모델·솔버·점수 전송·파일 쓰기는 호출하지 않는다. */
@Component
@RequiredArgsConstructor
public final class SavedScheduleReview {
    private final DevDataset dataset;
    private final JsonMapper json;
    private final ConstraintValidator validator;
    private final PlanScorer scorer;

    /** 한 실행에서 새 기준과 이전 기준이 섞이지 않도록 완료한 회차가 모두 확인될 때만 보충한다. */
    public Run supplement(Run run) {
        if (run.items().stream().noneMatch(item -> "COMPLETED".equals(item.status())
                && item.detail() != null && item.detail().exclusions() == null)) {
            return run;
        }
        var items = new ArrayList<Item>();
        for (var item : run.items()) {
            if (!"COMPLETED".equals(item.status())) {
                items.add(item);
                continue;
            }
            try {
                var reviewed = review(item);
                if (reviewed == null) {
                    return run;
                }
                items.add(reviewed);
            } catch (IllegalArgumentException | IllegalStateException | ConstraintException invalid) {
                // 자료가 바뀌거나 예전 형식을 해석할 수 없는 경우에도 당시 결과는 조회할 수 있어야 한다.
                return run;
            }
        }
        return run.toBuilder().items(List.copyOf(items)).build();
    }

    private Item review(Item item) {
        var id = item.scenarioId();
        var saved = item.detail();
        if (saved == null || saved.exclusions() != null || saved.visits() == null || saved.expected() == null
                || saved.extracted() == null || item.scheduleHash() == null || item.metrics() == null
                || saved.visits().stream().anyMatch(Objects::isNull)
                || !dataset.inputHash(id).equals(item.inputHash())
                || !dataset.answerHash(id).equals(item.answerHash())) {
            return null;
        }
        var scenario = dataset.scenario(id);
        var expected = normalized(saved.expected());
        if (!expected.equals(PlanAssessment.expectedRules(dataset.answers(id), json))) {
            return null;
        }
        var extracted = normalized(saved.extracted());
        var truth = PlanConditions.planningInput(scenario, expected, json, validator);
        var input = PlanConditions.planningInput(scenario, extracted, json, validator);
        var days = days(scenario.trip(), saved.visits());
        var plan = new Itinerary(days, scorer.expectedExclusions(input, days), null);
        // 저장 당시 해시는 날짜·방문·이동시간과 실제 제외 코드 전체를 포함한다.
        if (!item.scheduleHash().equals(PlanAssessment.scheduleHash(json, plan))) {
            return null;
        }
        var detail = saved.toBuilder().expected(PlanAssessment.rules(expected, truth, plan))
                .extracted(PlanAssessment.rules(extracted, input, plan))
                .exclusions(PlanAssessment.exclusions(input, plan))
                .reconstructed(true).originalMetrics(item.metrics()).build();
        var metrics = new HashMap<>(item.metrics());
        PlanAssessment.interpretation(metrics, expected, extracted);
        PlanAssessment.scheduleMetrics(metrics, detail, truth, plan);
        return item.toBuilder().metrics(Map.copyOf(metrics)).detail(detail).build();
    }

    private List<Rule> normalized(List<Benchmark.Rule> records) {
        if (records.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("저장한 조건이 누락됐습니다.");
        }
        return records.stream().map(rule -> Rule.from(new Condition(rule.type(), rule.cardId(),
                rule.params(), null))).distinct().toList();
    }

    /** 일별 방문 시각은 저장본에서, 누락된 이동 분 수와 빈 날은 같은 입력에서 복원한다. */
    private List<Itinerary.Day> days(Trip trip, List<Benchmark.Visit> visits) {
        var places = new HashMap<Long, Long>();
        trip.candidates().forEach(card -> places.put(card.cardId(), card.placeId()));
        var days = new ArrayList<Itinerary.Day>();
        int i = 0;
        for (int offset = 0; offset < trip.dayCount(); offset++) {
            var date = trip.startDate().plusDays(offset);
            var stops = new ArrayList<Itinerary.Stop>();
            long from = trip.lodgingId();
            while (i < visits.size() && date.equals(visits.get(i).date())) {
                var visit = visits.get(i++);
                var place = places.get(visit.cardId());
                if (place == null || visit.arriveAt() == null || visit.departAt() == null) {
                    throw new IllegalArgumentException("방문 장소나 시간이 누락됐습니다.");
                }
                stops.add(new Itinerary.Stop(visit.cardId(), visit.arriveAt(), visit.departAt(),
                        trip.travel(from, place)));
                from = place;
            }
            days.add(new Itinerary.Day(date, stops, trip.travel(from, trip.lodgingId())));
        }
        if (i != visits.size()) {
            throw new IllegalArgumentException("여행 기간과 저장한 방문 날짜가 다릅니다.");
        }
        return days;
    }
}
