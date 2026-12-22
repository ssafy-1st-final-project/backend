package com.travelcanvas.backend.model.service.arrange;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.dao.ArrangementMapper.SavedLabels;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse.Assignment;
import com.travelcanvas.backend.model.service.arrange.ArrangementModel.Input;
import com.travelcanvas.backend.model.service.arrange.JejuRules.Labels;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import static com.travelcanvas.backend.model.service.arrange.JejuRules.REGION;
import static com.travelcanvas.backend.model.service.arrange.JejuRules.THEME;
import static com.travelcanvas.backend.model.service.arrange.JejuRules.UNKNOWN;

@Service
@RequiredArgsConstructor
public class ArrangementClassifier {
    private static final int BATCH_SIZE = 10;
    private static final int MAX_PARALLEL_CALLS = 3;

    private final JejuRules rules;
    private final Optional<ArrangementModel> model;
    private final ArrangementPrompt prompt;
    private final AiCallRunner calls;
    private final JsonMapper json;

    public record Result(Map<Long, Labels> labels, String model, String hash, String reason) {
        public String mode() {
            return reason == null ? "AI" : "RULE_ONLY";
        }
    }

    private record Slot(long cardId, String axis) {
    }

    /** 양쪽 조회는 카드 ID순이다. 한 장이라도 달라지면 현재 카드 전체를 다시 분류한다. */
    Optional<Result> reuse(List<Card> cards, List<SavedLabels> saved) {
        if (saved.isEmpty() || cards.size() != saved.size() || model.isEmpty()) {
            return Optional.empty();
        }
        var source = saved.getFirst();
        if (!model.orElseThrow().name().equals(source.model()) || !prompt.hash.equals(source.promptHash())) {
            return Optional.empty();
        }
        var labels = new LinkedHashMap<Long, Labels>();
        for (int i = 0; i < cards.size(); i++) {
            var card = cards.get(i);
            var row = saved.get(i);
            if (card.cardId() != row.cardId() || card.version() != row.cardVersion()) {
                return Optional.empty();
            }
            var region = Assignment.builder().key(row.regionKey()).origin(row.regionOrigin())
                    .sourceSpan(row.regionSpan()).build();
            var theme = Assignment.builder().key(row.themeKey()).origin(row.themeOrigin())
                    .sourceSpan(row.themeSpan()).build();
            labels.put(card.cardId(), new Labels(region, theme));
        }
        // 기준만 바꿀 때는 직전 실패도 유지한다. 명시적인 재시도는 미리보기 ID 없이 요청한다.
        return Optional.of(new Result(labels, source.model(), source.promptHash(), source.fallbackReason()));
    }

    /** 규칙 결과를 보존하고 장소가 없는 카드의 권역과 미분류 테마를 모델에 요청한다. */
    public Result classify(long boardId, List<Card> cards, AiTracing.Trace trace) {
        var baseline = new LinkedHashMap<Long, Labels>();
        var inputs = new LinkedHashMap<Long, Input>();
        try (var step = trace.step("rules")) {
            classifyByRules(cards, baseline, inputs);
        }
        if (inputs.isEmpty() || model.isEmpty()) {
            return new Result(baseline, null, null, inputs.isEmpty() ? "NO_MODEL_NEEDED" : "AI_DISABLED");
        }
        var result = classifyInputs(boardId, inputs, trace);
        apply(baseline, result.value());
        return new Result(baseline, model.orElseThrow().name(), prompt.hash, result.reason());
    }

    private void apply(Map<Long, Labels> baseline, Map<Slot, Assignment> accepted) {
        if (accepted != null) {
            baseline.replaceAll((id, labels) -> new Labels(
                    accepted.getOrDefault(new Slot(id, REGION), labels.region()),
                    accepted.getOrDefault(new Slot(id, THEME), labels.theme())));
        }
    }

    /** 카드끼리 참조하지 않는 정리만 나눈다. 한 묶음이라도 실패하면 전체에 규칙을 적용한다. */
    private AiCallRunner.Result<Map<Slot, Assignment>> classifyInputs(
            long boardId, Map<Long, Input> inputs, AiTracing.Trace trace) {
        if (inputs.size() <= BATCH_SIZE) {
            return requestBatch(boardId, inputs, trace);
        }
        var cards = List.copyOf(inputs.values());
        var accepted = new HashMap<Slot, Assignment>();
        try (var executor = Executors.newFixedThreadPool(MAX_PARALLEL_CALLS, Thread.ofVirtual().factory())) {
            var requests = new ArrayList<CompletableFuture<AiCallRunner.Result<Map<Slot, Assignment>>>>();
            for (int start = 0; start < cards.size(); start += BATCH_SIZE) {
                var batch = new LinkedHashMap<Long, Input>();
                for (var card : cards.subList(start, Math.min(start + BATCH_SIZE, cards.size()))) {
                    batch.put(card.cardId(), card);
                }
                requests.add(CompletableFuture.supplyAsync(
                        () -> requestBatch(boardId, batch, trace), executor));
            }
            for (var request : requests) {
                var result = request.join();
                if (result.value() == null) {
                    return result;
                }
                accepted.putAll(result.value());
            }
        }
        return new AiCallRunner.Result<>(accepted, null);
    }

    private AiCallRunner.Result<Map<Slot, Assignment>> requestBatch(
            long boardId, Map<Long, Input> inputs, AiTracing.Trace trace) {
        var request = new AiCallRunner.Request(boardId, "ARRANGE", model.orElseThrow(), ArrangementPrompt.FILE,
                prompt.hash, prompt.system, prompt.schema, OpenAiArrangementModel.MAX_OUTPUT,
                json.writeValueAsString(inputs.values()));
        return calls.run(trace, request, raw -> validate(raw, inputs));
    }

    private void classifyByRules(List<Card> cards, Map<Long, Labels> baseline, Map<Long, Input> inputs) {
        for (var card : cards) {
            var labels = rules.classify(card);
            baseline.put(card.cardId(), labels);
            if (card.nameDesc() == null || card.nameDesc().isBlank()) {
                continue;
            }
            var axes = new ArrayList<String>();
            if (card.placeId() == null) {
                axes.add(REGION);
            }
            if (UNKNOWN.equals(labels.theme().key())) {
                axes.add(THEME);
            }
            if (!axes.isEmpty()) {
                inputs.put(card.cardId(), new Input(card.cardId(), card.category(), card.nameDesc(), axes));
            }
        }
    }

    /** 보드 외 ID, 요청하지 않은 축, 중복 배정, 허용 목록 밖의 값과 원문에 없는 근거를 버린다. */
    private Map<Slot, Assignment> validate(String raw, Map<Long, Input> inputs) {
        var document = json.readTree(raw);
        var rows = document.path("assignments");
        if (!rows.isArray() || document.size() != 1) {
            throw new IllegalArgumentException("INVALID_SCHEMA");
        }
        var accepted = new HashMap<Slot, Assignment>();
        var seen = new HashSet<Slot>();
        for (var row : rows) {
            var id = row.path("cardId");
            if (!id.isIntegralNumber() || !id.canConvertToLong() || row.size() != 4
                    || !row.path("axis").isString() || !row.path("key").isString()
                    || !row.path("sourceSpan").isString()) {
                throw new IllegalArgumentException("INVALID_SCHEMA");
            }
            var input = inputs.get(id.asLong());
            String axis = row.get("axis").asString();
            String span = row.get("sourceSpan").asString();
            boolean rejected = input != null && (span.isBlank() || span.codePointCount(0, span.length()) > 100
                    || !input.nameDesc().contains(span));
            if (input == null || !input.axes().contains(axis)) {
                continue;
            }
            var slot = new Slot(input.cardId(), axis);
            if (!seen.add(slot)) {
                accepted.remove(slot);
                continue;
            }
            String key = row.get("key").asString();
            if (rules.options(axis).containsKey(key) && !rejected) {
                accepted.put(slot, Assignment.builder().key(key).origin("LLM").sourceSpan(span).build());
            }
        }
        return accepted;
    }
}
