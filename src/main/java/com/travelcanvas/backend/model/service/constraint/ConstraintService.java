package com.travelcanvas.backend.model.service.constraint;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.exception.ConstraintException;
import com.travelcanvas.backend.exception.ConstraintException.Reason;
import com.travelcanvas.backend.model.dao.BoardMapper;
import com.travelcanvas.backend.model.dao.BoardMemberMapper;
import com.travelcanvas.backend.model.dao.ConstraintMapper;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Candidate;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Item;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Selection;
import com.travelcanvas.backend.model.dto.constraint.CandidateSetResponse;
import com.travelcanvas.backend.model.dto.constraint.CandidateSetResponse.CardSnapshot;
import com.travelcanvas.backend.model.dto.constraint.ConstraintResponse;
import com.travelcanvas.backend.model.dto.constraint.CreateCandidateSetRequest;
import com.travelcanvas.backend.model.dto.constraint.InterpretationResponse;
import com.travelcanvas.backend.model.dto.constraint.UpdateConstraintRequest;
import com.travelcanvas.backend.model.dto.constraint.UpdateRequiredVisitRequest;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel.Input;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class ConstraintService {
    private static final TypeReference<Map<String, Object>> PARAMS = new TypeReference<>() {};
    private final BoardMapper boards;
    private final BoardMemberMapper members;
    private final ConstraintMapper mapper;
    private final ConstraintInterpreter interpreter;
    private final AiTracing tracing;
    private final ConstraintValidator validator;
    private final TransactionTemplate transactions;
    private final JsonMapper json;

    private record Snapshot(Selection selection, List<Candidate> cards) {
        int tripDays() {
            return Math.toIntExact(ChronoUnit.DAYS.between(selection.startDate(), selection.endDate()) + 1);
        }
    }

    /** 보드 잠금 안에서 검증한 카드 값을 그대로 저장한다. 이후 원본 변경은 이 묶음에 반영하지 않는다. */
    @Transactional
    public CandidateSetResponse create(long boardId, long userId, CreateCandidateSetRequest request) {
        lockForMember(boardId, userId);
        var ids = new ArrayList<Long>();
        if (request.cardIds() == null || request.cardIds().isEmpty()) {
            throw new ConstraintException(Reason.INVALID_CANDIDATE);
        }
        for (var id : request.cardIds()) {
            if (id == null || !id.isIntegralNumber() || !id.canConvertToLong() || id.asLong() <= 0) {
                throw new ConstraintException(Reason.INVALID_CANDIDATE);
            }
            ids.add(id.asLong());
        }
        var cards = mapper.selectedCards(boardId, ids);
        if (cards.size() != ids.size() || cards.stream().anyMatch(CategoryRules::ineligible)) {
            throw new ConstraintException(Reason.INVALID_CANDIDATE);
        }
        var set = new ConstraintMapper.NewSet(boardId, userId);
        mapper.insertSet(set);
        mapper.insertCandidates(set.getId(), cards);
        var snapshots = new HashMap<Long, CardSnapshot>();
        for (var card : cards) {
            snapshots.put(card.cardId(), CardSnapshot.builder().cardId(card.cardId()).category(card.category())
                    .nameDesc(card.nameDesc()).placeId(card.placeId()).placeName(card.placeName()).build());
        }
        return CandidateSetResponse.builder().candidateSetId(set.getId()).cardIds(ids)
                .candidates(ids.stream().map(snapshots::get).toList())
                .missingLocationCardIds(missingLocations(cards)).build();
    }

    /** 두 짧은 트랜잭션 사이에서만 모델을 호출한다. 저장 직전에 권한과 해석 입력을 다시 확인한다. */
    public InterpretationResponse interpret(long setId, long userId) {
        long boardId = requireId(mapper.boardForSet(setId));
        var before = transactions.execute(status -> snapshot(boardId, setId, userId));
        var inputs = before.cards().stream().map(c -> new Input(
                c.cardId(), c.category(), c.nameDesc(), c.placeName())).toList();
        // 모델이 성공해도 조건 저장 시점에 권한이나 버전 검사가 실패할 수 있다.
        var trace = tracing.start("plan");
        try {
            var result = interpreter.interpret(boardId, inputs, before.tripDays(), trace);
            var response = transactions.execute(status -> {
                if (!before.equals(snapshot(boardId, setId, userId))) {
                    throw new ConstraintException(Reason.CANDIDATE_SET_STALE);
                }
                refreshConditions(setId, inputs, before, result.conditions());
                mapper.saveInterpretation(setId, trace.traceId(), trace.spanId());
                return InterpretationResponse.builder().candidateSetId(setId)
                        .mode(result.reason() == null ? "AI" : "RULE_ONLY").reason(result.reason())
                        .constraints(mapper.conditions(setId).stream().map(this::toResponse).toList())
                        .missingLocationCardIds(missingLocations(before.cards())).build();
            });
            trace.outcome(result.reason() == null ? "AI" : result.reason());
            return response;
        } catch (RuntimeException failure) {
            trace.fail();
            trace.outcome(failure instanceof ConstraintException error ? error.getReason().name() : "FAILED");
            throw failure;
        } finally {
            trace.close();
        }
    }

    /** 재해석과 규칙 모드 모두에서 사용자 수정은 기존 ID와 활성 상태를 유지한다. */
    private void refreshConditions(long setId, List<Input> inputs, Snapshot before, List<Condition> generated) {
        mapper.deleteGenerated(setId);
        var cards = new HashMap<Long, Input>();
        inputs.forEach(card -> cards.put(card.cardId(), card));
        var retired = new ArrayList<Long>();
        var proposals = new ArrayList<>(generated);
        // 예전 중복 수정은 끈 조건을 우선하고, 상태가 같으면 가장 작은 ID를 유지한다.
        record DurationKey(long cardId, long minutes) {
        }
        var durations = new HashSet<DurationKey>();
        var edits = mapper.conditions(setId).stream()
                .sorted(Comparator.comparing(Item::enabled).thenComparing(Item::constraintId)).toList();
        for (var row : edits) {
            var edit = new Condition(row.type(), row.cardId(), json.readValue(row.paramsJson(), PARAMS),
                    row.sourceSpan());
            if (!canKeep(edit, row.enabled(), cards, before, generated)) {
                retired.add(row.constraintId());
                continue;
            }
            var type = ConstraintType.valueOf(edit.type());
            if (type == ConstraintType.DURATION) {
                var key = new DurationKey(edit.cardId(), ConstraintType.number(edit.params(), "minutes"));
                if (!durations.add(key)) {
                    retired.add(row.constraintId());
                    continue;
                }
                // 체류시간을 직접 수정하거나 끈 후보에는 새 자동 체류시간을 적용하지 않는다.
                proposals.removeIf(edit::sameSubject);
                continue;
            }
            proposals.removeIf(p -> edit.sameSubject(p) && (edit.sourceSpan() == null
                    || type.sameProposal(edit, p, cards.get(edit.cardId()), before.tripDays())));
        }
        if (!retired.isEmpty()) {
            mapper.retireEdits(setId, retired);
        }
        if (!proposals.isEmpty()) {
            mapper.insertConditions(setId, proposals.stream().map(this::toItem).toList());
        }
    }

    /** 설명이나 날짜 범위가 바뀌었다면 새 입력에 여전히 적용할 수 있는 수정만 사용한다. */
    private boolean canKeep(Condition edit, boolean enabled, Map<Long, Input> cards, Snapshot before,
                            List<Condition> generated) {
        try {
            validator.validateParams(edit.type(), edit.params(), before.tripDays());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        var type = ConstraintType.valueOf(edit.type());
        var card = cards.get(edit.cardId());
        if (edit.sourceSpan() == null) {
            // 패널에서 직접 저장한 조건에는 인용할 원문이 없다.
            return card != null && (type == ConstraintType.MUST_VISIT || type == ConstraintType.TIME_WINDOW
                    || type == ConstraintType.DAY_PIN || (type == ConstraintType.DURATION && enabled));
        }
        if (!validator.hasEvidence(type, edit, cards, true)) {
            return false;
        }
        // 입력이 바뀌고 기존 날짜·시간대가 선택지에 포함되면 이전 수정을 자동 적용하지 않는다.
        if ((type == ConstraintType.TIME_WINDOW || type == ConstraintType.DAY_PIN)
                && !before.selection().hasCurrentConditions()
                && generated.stream().filter(edit::sameSubject)
                        .noneMatch(p -> type.sameProposal(edit, p, card, before.tripDays()))) {
            return generated.stream().noneMatch(p -> p.cardId() == edit.cardId() && "UNSUPPORTED".equals(p.type())
                    && p.sourceSpan().contains(edit.sourceSpan()) && TimeExpression.hasMultipleValues(card, edit, p));
        }
        return true;
    }

    /** 근거와 소속 카드는 서버의 원본을 사용하고 사용자가 수정한 값과 출처만 갱신한다. */
    public ConstraintResponse update(long id, long userId, UpdateConstraintRequest request) {
        long setId = requireId(mapper.setForConstraint(id));
        long boardId = requireId(mapper.boardForSet(setId));
        return transactions.execute(status -> {
            var current = snapshot(boardId, setId, userId);
            if (!current.selection().hasCurrentConditions()) {
                throw new ConstraintException(Reason.CANDIDATE_SET_STALE);
            }
            var item = mapper.conditions(setId).stream().filter(row -> row.constraintId() == id)
                    .findFirst().orElseThrow(() -> new ConstraintException(Reason.NOT_FOUND));
            var changed = edit(item, request, current.tripDays());
            mapper.updateCondition(id, changed.paramsJson(), changed.enabled());
            mapper.advanceAfterEdit(setId);
            return toResponse(changed);
        });
    }

    private Item edit(Item item, UpdateConstraintRequest request, int tripDays) {
        var enabled = request.enabled();
        var params = request.params();
        if ("UNSUPPORTED".equals(item.type()) || (enabled == null && params == null)
                || (enabled != null && !enabled.isBoolean())) {
            throw new ConstraintException(Reason.VALIDATION);
        }
        if ("DURATION".equals(item.type()) && item.sourceSpan() == null && (params == null || enabled != null)) {
            throw new ConstraintException(Reason.VALIDATION, "기본 체류시간에서 시작한 조건은 분 수만 변경할 수 있습니다.");
        }
        String values = item.paramsJson();
        if (params != null) {
            if (!params.isObject() || !ConstraintType.valueOf(item.type()).editableParams()) {
                throw new ConstraintException(Reason.VALIDATION);
            }
            try {
                validator.validateParams(item.type(), json.convertValue(params, PARAMS), tripDays);
            } catch (IllegalArgumentException invalid) {
                throw new ConstraintException(Reason.VALIDATION);
            }
            values = json.writeValueAsString(params);
        }
        boolean active = enabled == null
                ? item.enabled() || (params != null && "DURATION".equals(item.type())) : enabled.asBoolean();
        return new Item(item.constraintId(), item.cardId(), item.type(), values, item.sourceSpan(),
                "USER", active);
    }

    /** 모델이 제안하지 않은 후보도 보드 잠금 안에서 필수 방문으로 저장한다. */
    public ConstraintResponse updateRequiredVisit(long setId, long cardId, long userId,
                                                  UpdateRequiredVisitRequest request) {
        if (request.enabled() == null || !request.enabled().isBoolean()) {
            throw new ConstraintException(Reason.VALIDATION);
        }
        boolean enabled = request.enabled().asBoolean();
        long boardId = requireId(mapper.boardForSet(setId));
        return transactions.execute(status -> {
            currentCandidate(boardId, setId, cardId, userId);
            var existing = conditionsFor(setId, cardId, "MUST_VISIT");
            if (existing.isEmpty()) {
                mapper.insertConditions(setId, List.of(new Item(null, cardId, "MUST_VISIT", "{}", null,
                        "USER", enabled)));
            } else {
                existing.forEach(item -> mapper.updateCondition(item.constraintId(), item.paramsJson(), enabled));
            }
            mapper.advanceAfterEdit(setId);
            return toResponse(conditionsFor(setId, cardId, "MUST_VISIT").getFirst());
        });
    }

    /** 해석 결과에 없던 조건을 같은 묶음에 저장하고, 재시도 시 같은 행을 사용한다. */
    public ConstraintResponse setCandidateCondition(long setId, long cardId, String type, long userId,
                                                    UpdateConstraintRequest request) {
        if (!List.of("TIME_WINDOW", "DAY_PIN", "DURATION").contains(type)
                || request.params() == null || request.enabled() != null) {
            throw new ConstraintException(Reason.VALIDATION);
        }
        long boardId = requireId(mapper.boardForSet(setId));
        return transactions.execute(status -> {
            var current = currentCandidate(boardId, setId, cardId, userId);
            var existing = conditionsFor(setId, cardId, type);
            if (existing.size() > 1) {
                throw new ConstraintException(Reason.CANDIDATE_SET_STALE);
            }
            var item = existing.isEmpty() ? new Item(null, cardId, type, "{}", null, "USER", true)
                    : existing.getFirst();
            var changed = edit(item, request, current.tripDays());
            if (changed.constraintId() == null) {
                mapper.insertConditions(setId, List.of(changed));
                changed = conditionsFor(setId, cardId, type).getFirst();
            } else {
                mapper.updateCondition(changed.constraintId(), changed.paramsJson(), changed.enabled());
            }
            mapper.advanceAfterEdit(setId);
            return toResponse(changed);
        });
    }

    private Snapshot currentCandidate(long boardId, long setId, long cardId, long userId) {
        var current = snapshot(boardId, setId, userId);
        if (!current.selection().hasCurrentConditions()) {
            throw new ConstraintException(Reason.CANDIDATE_SET_STALE);
        }
        if (current.cards().stream().noneMatch(card -> card.cardId() == cardId)) {
            throw new ConstraintException(Reason.NOT_FOUND);
        }
        return current;
    }

    private List<Item> conditionsFor(long setId, long cardId, String type) {
        return mapper.conditions(setId).stream()
                .filter(item -> item.cardId() == cardId && type.equals(item.type())).toList();
    }

    private Snapshot snapshot(long boardId, long setId, long userId) {
        lockForMember(boardId, userId);
        var selection = mapper.selection(setId);
        if (selection == null) {
            throw new ConstraintException(Reason.NOT_FOUND);
        }
        var cards = mapper.candidates(setId);
        if (cards.isEmpty() || cards.stream().anyMatch(CategoryRules::ineligible)) {
            throw new ConstraintException(Reason.CANDIDATE_SET_STALE);
        }
        return new Snapshot(selection, cards);
    }

    private void lockForMember(long boardId, long userId) {
        requireId(boards.lockBoard(boardId));
        if (!Boolean.TRUE.equals(members.isMember(boardId, userId))) {
            throw new ConstraintException(Reason.BOARD_FORBIDDEN);
        }
    }

    private static long requireId(Long id) {
        if (id == null) {
            throw new ConstraintException(Reason.NOT_FOUND);
        }
        return id;
    }

    private static List<Long> missingLocations(List<Candidate> cards) {
        return cards.stream().filter(c -> c.placeId() == null).map(Candidate::cardId).toList();
    }

    private Item toItem(Condition condition) {
        return new Item(null, condition.cardId(), condition.type(), json.writeValueAsString(condition.params()),
                condition.sourceSpan(), condition.sourceSpan() == null ? "CATEGORY_RULE" : "LLM",
                !"UNSUPPORTED".equals(condition.type()));
    }

    private ConstraintResponse toResponse(Item item) {
        return ConstraintResponse.builder().constraintId(item.constraintId()).cardId(item.cardId())
                .type(item.type()).params(json.readValue(item.paramsJson(), PARAMS)).sourceSpan(item.sourceSpan())
                .origin(item.origin()).enabled(item.enabled()).build();
    }
}
