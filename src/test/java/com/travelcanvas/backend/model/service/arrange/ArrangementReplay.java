package com.travelcanvas.backend.model.service.arrange;

import java.io.IOException;
import java.math.BigDecimal;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.ai.AiModel.Answer;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.arrange.ArrangementClassifier.Result;
import com.travelcanvas.backend.model.service.arrange.ArrangementModel.Input;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Trace;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 실제 분류기가 요청한 카드와 축만 평가한다. 정답은 이 클래스에 전달하지 않는다. */
public final class ArrangementReplay {
    public record Slot(long cardId, String axis) {
    }

    public record Prediction(Result result, Set<Slot> proposals) {
    }

    private final JsonMapper json;
    private final JejuRules rules;
    private final ArrangementPrompt prompt;

    public ArrangementReplay(JsonMapper json) throws IOException, NoSuchAlgorithmException {
        this.json = json;
        rules = new JejuRules(json);
        prompt = new ArrangementPrompt();
    }

    public boolean validAnswer(String axis, String label) {
        return label != null && (JejuRules.UNKNOWN.equals(label) || rules.options(axis).containsKey(label));
    }

    /** G0에는 모델을 등록하지 않는다. G1은 고정 응답과 모의 장부로 호출 경로를 검증한다. */
    public Prediction classify(List<Card> cards, JsonNode reply, Trace trace) {
        var requested = new HashSet<Slot>();
        var ledger = mock(AiCallMapper.class);
        when(ledger.totalCost(anyString())).thenReturn(BigDecimal.ZERO);
        doAnswer(call -> {
            call.<AiCallMapper.Call>getArgument(0).setId(1L);
            return null;
        }).when(ledger).reserve(any());
        var calls = new AiCallRunner(ledger, AiProvider.OPENAI, BigDecimal.ONE);
        var model = reply == null ? Optional.<ArrangementModel>empty() : Optional.of(fixedModel(reply, requested));
        var classifier = new ArrangementClassifier(rules, model, prompt, calls, json);
        var result = classifier.classify(1L, cards, trace);
        if (reply == null) {
            return new Prediction(result, Set.of());
        }
        var rows = reply.path("assignments");
        if (!rows.isArray() || reply.size() != 1 || (!requested.isEmpty() && !"AI".equals(result.mode()))
                || (requested.isEmpty() && !rows.isEmpty())) {
            throw new IllegalArgumentException("G1 고정 응답 형식 또는 분류 실행을 확인하세요.");
        }

        // 요청 밖의 축, 중복, 잘못된 키를 인용 실패로 집계하지 않도록 시험 자료에서 차단한다.
        var proposals = new HashSet<Slot>();
        for (var row : rows) {
            var slot = new Slot(row.path("cardId").asLong(), row.path("axis").asString());
            if (!requested.contains(slot) || !proposals.add(slot)
                    || !rules.options(slot.axis()).containsKey(row.path("key").asString())) {
                throw new IllegalArgumentException("G1 고정 응답의 카드·축·배정값을 확인하세요.");
            }
        }
        return new Prediction(result, Set.copyOf(proposals));
    }

    private ArrangementModel fixedModel(JsonNode reply, Set<Slot> requested) {
        var model = mock(ArrangementModel.class);
        when(model.name()).thenReturn("FIXED");
        when(model.call(anyString(), anyString())).thenAnswer(call -> {
            String input = call.getArgument(1);
            for (var card : json.readValue(input, Input[].class)) {
                card.axes().forEach(axis -> requested.add(new Slot(card.cardId(), axis)));
            }
            return new Answer(json.writeValueAsString(reply), 0, 0);
        });
        return model;
    }
}
