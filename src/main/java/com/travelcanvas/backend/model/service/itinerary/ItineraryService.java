package com.travelcanvas.backend.model.service.itinerary;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.travelcanvas.backend.exception.ConstraintException;
import com.travelcanvas.backend.exception.ConstraintException.Reason;
import com.travelcanvas.backend.exception.PlanConflictException;
import com.travelcanvas.backend.exception.RoutingUnavailableException;
import com.travelcanvas.backend.model.dao.BoardMapper;
import com.travelcanvas.backend.model.dao.BoardMemberMapper;
import com.travelcanvas.backend.model.dao.ConstraintMapper;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Candidate;
import com.travelcanvas.backend.model.dao.ItineraryMapper;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryConfirmationResponse;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse.CardSnapshot;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse.Day;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse.Exclusion;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse.Score;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse.Stop;
import com.travelcanvas.backend.model.service.eval.PlanScorer;
import com.travelcanvas.backend.model.service.itinerary.TravelTimeProvider.Matrix;
import com.travelcanvas.backend.model.service.planner.Itinerary;
import com.travelcanvas.backend.model.service.planner.ItineraryPlanner;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class ItineraryService {
    private final BoardMapper boards;
    private final BoardMemberMapper members;
    private final ConstraintMapper sets;
    private final ItineraryMapper mapper;
    private final TransactionTemplate transactions;
    private final Optional<TravelTimeProvider> routing;
    private final ItineraryPlanner planner;
    private final PlanScorer scorer;
    private final AiTracing tracing;
    private final JsonMapper json;

    private record Snapshot(ItineraryInput input, String traceId, String spanId) {
    }

    /** 계산 중에는 보드 잠금을 놓고, 저장 직전에 권한과 입력 전체를 다시 확인한다. */
    public ItineraryResponse calculate(long setId, long userId) {
        Long boardId = sets.boardForSet(setId);
        if (boardId == null) {
            throw new ConstraintException(Reason.NOT_FOUND);
        }
        var snapshot = transactions.execute(status -> snapshot(boardId, setId, userId));
        var before = snapshot.input();
        before.validate();
        try (var trace = tracing.resumePlan(snapshot.traceId(), snapshot.spanId())) {
            try {
                var result = solveAndSave(boardId, setId, userId, before, trace);
                trace.outcome("SUCCESS");
                return result;
            } catch (RuntimeException failure) {
                markFailure(trace, failure);
                throw failure;
            }
        }
    }

    private ItineraryResponse solveAndSave(long boardId, long setId, long userId, ItineraryInput before,
                                           AiTracing.Trace trace) {
        ItineraryResponse result;
        try {
            result = solve(before, trace);
        } catch (PlanConflictException conflict) {
            // 충돌 조건도 계산 도중 교체될 수 있다. 이전 조건 ID를 사용자에게 돌려주지 않는다.
            transactions.executeWithoutResult(status -> verify(boardId, setId, userId, before));
            throw conflict;
        }
        return transactions.execute(status -> {
            verify(boardId, setId, userId, before);
            return save(setId, result);
        });
    }

    /** 예외 메시지와 충돌한 조건 ID는 추적에 남기지 않는다. */
    private static void markFailure(AiTracing.Step step, RuntimeException failure) {
        step.fail();
        step.outcome(switch (failure) {
            case RoutingUnavailableException ignored -> "ROUTING_UNAVAILABLE";
            case PlanConflictException ignored -> "NO_FEASIBLE_PLAN";
            case ConstraintException constraint -> constraint.getReason().name();
            default -> "FAILED";
        });
    }

    /** 저장한 초안 자체를 확정한다. 원본 카드나 현재 조건으로 다시 계산하지 않는다. */
    public ItineraryConfirmationResponse confirm(long itineraryId, long userId) {
        // MySQL REPEATABLE READ에서 권한 조회가 보드 잠금 전의 상태를 읽지 않도록 보드 ID는 먼저 찾는다.
        Long boardId = mapper.boardForItinerary(itineraryId);
        if (boardId == null) {
            throw new ConstraintException(Reason.NOT_FOUND, "일정을 찾을 수 없습니다.");
        }
        return transactions.execute(transaction -> {
            lockForMember(boardId, userId);
            String status = mapper.lockStatus(itineraryId, boardId);
            if (status == null) {
                throw new ConstraintException(Reason.NOT_FOUND, "일정을 찾을 수 없습니다.");
            }
            if (!"CONFIRMED".equals(status) && mapper.confirmDraft(itineraryId) != 1) {
                throw new ConstraintException(Reason.ITINERARY_STALE, "확정할 수 없는 초안입니다. 다시 계산해 주세요.");
            }
            return ItineraryConfirmationResponse.builder().itineraryId(itineraryId).status("CONFIRMED").build();
        });
    }

    private void lockForMember(long boardId, long userId) {
        if (boards.lockBoard(boardId) == null) {
            throw new ConstraintException(Reason.NOT_FOUND);
        }
        if (!Boolean.TRUE.equals(members.isMember(boardId, userId))) {
            throw new ConstraintException(Reason.BOARD_FORBIDDEN);
        }
    }

    private Snapshot snapshot(long boardId, long setId, long userId) {
        lockForMember(boardId, userId);
        var selection = sets.selection(setId);
        if (selection == null) {
            throw new ConstraintException(Reason.NOT_FOUND);
        }
        var settings = mapper.settings(setId);
        var input = new ItineraryInput(selection, settings.dayStart(), settings.dayEnd(), settings.lodgingId(),
                sets.candidates(setId), sets.conditions(setId), mapper.places(setId, settings.lodgingId()),
                mapper.forecasts(boardId));
        return new Snapshot(input, settings.traceId(), settings.spanId());
    }

    private void verify(long boardId, long setId, long userId, ItineraryInput before) {
        if (!before.equals(snapshot(boardId, setId, userId).input())) {
            throw new ConstraintException(Reason.ITINERARY_STALE);
        }
    }

    /** 위치가 없거나 모두 숙소와 같은 장소면 이동 구간이 없다. */
    private Matrix travelTimes(ItineraryInput input) {
        var destinations = input.cards().stream().map(Candidate::placeId).filter(Objects::nonNull).distinct().toList();
        Long lodging = input.lodgingId();
        if (destinations.stream().allMatch(id -> id.equals(lodging))) {
            return new Matrix(lodging == null ? 0L : lodging, Map.of(), false);
        }
        return routing.flatMap(provider -> provider.resolve(lodging, destinations))
                .filter(matrix -> lodging == null || matrix.originId() == lodging)
                .orElseThrow(RoutingUnavailableException::new);
    }

    private ItineraryResponse solve(ItineraryInput input, AiTracing.Trace trace) {
        var matrix = travelTimes(input);
        var prepared = input.prepare(json, matrix);
        Itinerary plan;
        try (var step = trace.step("solver")) {
            step.count("candidate_count", input.cards().size());
            step.count("day_count", prepared.input().trip().dayCount());
            step.count("active_constraint_count", prepared.input().rules().size());
            try {
                plan = planner.plan(prepared.input());
                if (!scorer.feasible(prepared.input(), plan)) {
                    throw new IllegalStateException("일정 검산에 실패했습니다.");
                }
            } catch (RuntimeException failure) {
                markFailure(step, failure);
                throw failure;
            }
            step.count("visited_count", plan.days().stream().mapToLong(day -> day.stops().size()).sum());
            step.count("excluded_count", plan.exclusions().size());
            for (var reason : Itinerary.Reason.values()) {
                long count = plan.exclusions().stream().filter(item -> item.reasonCode() == reason).count();
                step.count("excluded_" + reason.name().toLowerCase(Locale.ROOT) + "_count", count);
            }
            step.outcome("SUCCESS");
        }
        try (var step = trace.step("explain")) {
            return response(input, plan, matrix.approximate(), prepared.unverified());
        }
    }

    /** 후보 저장 시점의 카드 표시 정보와 계산된 사유 문구를 초안에 담는다. */
    private static ItineraryResponse response(ItineraryInput input, Itinerary plan, boolean approximate,
                                              List<Long> unverified) {
        var snapshots = new HashMap<Long, CardSnapshot>();
        for (var card : input.cards()) {
            var name = card.nameDesc() == null || card.nameDesc().isBlank() ? card.placeName() : card.nameDesc();
            snapshots.put(card.cardId(), CardSnapshot.builder().displayName(name == null ? card.category() : name)
                    .category(card.category()).placeName(card.placeName()).build());
        }
        var days = new ArrayList<Day>();
        for (var day : plan.days()) {
            var stops = day.stops().stream().map(stop -> Stop.builder().cardId(stop.cardId())
                    .cardSnapshot(snapshots.get(stop.cardId())).arriveAt(stop.arriveAt())
                    .departAt(stop.departAt()).travelMin(stop.travelMin()).build()).toList();
            days.add(Day.builder().dayNo(days.size() + 1).date(day.date()).stops(stops)
                    .returnTravelMin(day.returnTravelMin()).build());
        }
        var exclusions = plan.exclusions().stream().map(e -> Exclusion.builder().cardId(e.cardId())
                .cardSnapshot(snapshots.get(e.cardId())).reasonCode(e.reasonCode().name())
                .text(e.reasonCode().text()).build()).toList();
        var score = Score.builder().hard(plan.score().hard()).medium(plan.score().medium())
                .soft(plan.score().soft()).build();
        return ItineraryResponse.builder().status("DRAFT").days(days).exclusions(exclusions).score(score)
                .approximateTravel(approximate).unverifiedHoursCardIds(unverified).build();
    }

    /** 방문·제외 모두 저장한 후보의 표시 정보를 함께 보존한다. */
    private ItineraryResponse save(long setId, ItineraryResponse result) {
        var score = result.score();
        var draft = new ItineraryMapper.Draft(setId, score.hard(), score.medium(), score.soft(),
                result.approximateTravel(), json.writeValueAsString(result.unverifiedHoursCardIds()));
        mapper.insertDraft(draft);
        mapper.insertDays(draft.getId(), result.days().stream()
                .map(d -> new ItineraryMapper.Day(d.dayNo(), d.date(), d.returnTravelMin())).toList());
        var stops = new ArrayList<ItineraryMapper.Stop>();
        for (var day : result.days()) {
            int seq = 1;
            for (var stop : day.stops()) {
                stops.add(new ItineraryMapper.Stop(day.dayNo(), seq++, stop.cardId(),
                        json.writeValueAsString(stop.cardSnapshot()), stop.arriveAt(), stop.departAt(),
                        stop.travelMin()));
            }
        }
        if (!stops.isEmpty()) {
            mapper.insertStops(draft.getId(), stops);
        }
        if (!result.exclusions().isEmpty()) {
            mapper.insertExclusions(draft.getId(), result.exclusions().stream().map(e ->
                    new ItineraryMapper.Exclusion(e.cardId(), json.writeValueAsString(e.cardSnapshot()),
                            e.reasonCode(), e.text())).toList());
        }
        return result.toBuilder().itineraryId(draft.getId()).build();
    }
}
