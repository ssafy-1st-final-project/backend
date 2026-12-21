package com.travelcanvas.backend.model.service.constraint;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.dao.AiCallMapper.Call;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.ai.AiModel.Answer;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 공유할 해석에는 모델이 제안한 명시 조건만 보관한다. 원문, 근거 구간과 카테고리 기본값은 제외한다. */
public record FixedInterpretation(String model, String promptHash, int proposed, int rejectedEvidence,
                                  List<Rule> conditions) {
    public record Rule(String type, long cardId, Map<String, Object> params) {
    }

    public FixedInterpretation {
        conditions = List.copyOf(conditions);
        boolean fixed = "FIXED".equals(model) && promptHash.matches("[a-f0-9]{64}");
        boolean none = "NONE".equals(model) && promptHash.isEmpty() && proposed == 0;
        if ((!fixed && !none) || proposed < 0 || rejectedEvidence < 0
                || proposed - conditions.size() < rejectedEvidence) {
            throw new IllegalArgumentException("저장된 해석의 모델·프롬프트·건수를 확인하세요.");
        }
    }

    /** 모델과 비용 장부만 모의 객체로 바꾸고 실제 조건 검증과 카테고리 기본값을 적용한다. */
    public static FixedInterpretation run(JsonMapper json, List<ConstraintModel.Input> cards, int days,
                                          JsonNode response, AiTracing.Trace trace) throws IOException {
        var model = mock(ConstraintModel.class);
        when(model.name()).thenReturn("FIXED");
        when(model.call(anyString(), anyString())).thenReturn(new Answer(json.writeValueAsString(response), 0, 0));
        var ledger = mock(AiCallMapper.class);
        when(ledger.totalCost(anyString())).thenReturn(BigDecimal.ZERO);
        doAnswer(invocation -> {
            invocation.<Call>getArgument(0).setId(1L);
            return null;
        }).when(ledger).reserve(any());

        var prompt = new ConstraintPrompt();
        var calls = new AiCallRunner(ledger, AiProvider.OPENAI, BigDecimal.ONE);
        var validator = new ConstraintValidator(json);
        var interpreter = new ConstraintInterpreter(Optional.of(model), validator, prompt, calls, json);
        var result = interpreter.interpret(1L, cards, days, trace);
        if ("NO_TEXT".equals(result.reason())) {
            return new FixedInterpretation("NONE", "", 0, 0, List.of());
        }
        if (result.reason() != null) {
            throw new IllegalArgumentException("고정 응답 해석 실패 (" + result.reason() + ")");
        }
        var accepted = result.conditions().stream()
                .filter(item -> item.sourceSpan() != null && !"UNSUPPORTED".equals(item.type()))
                .map(item -> new Rule(item.type(), item.cardId(), item.params())).toList();

        // 스키마 검증이 끝난 제안에 대해 운영 검증기의 근거 검사만 따로 집계한다.
        var inputs = cards.stream().collect(Collectors.toMap(ConstraintModel.Input::cardId, Function.identity()));
        var proposals = response.required("constraints");
        int rejected = 0;
        for (var row : proposals) {
            var item = json.treeToValue(row, Condition.class);
            var type = ConstraintType.valueOf(item.type());
            if (inputs.containsKey(item.cardId()) && (type != ConstraintType.ORDER
                    || inputs.containsKey(ConstraintType.number(item.params(), "afterCardId")))
                    && !validator.hasEvidence(type, item, inputs, false)) {
                rejected++;
            }
        }
        return new FixedInterpretation(model.name(), prompt.hash(prompt.system), proposals.size(), rejected, accepted);
    }
}
