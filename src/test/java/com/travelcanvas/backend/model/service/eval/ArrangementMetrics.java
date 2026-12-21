package com.travelcanvas.backend.model.service.eval;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.travelcanvas.backend.config.EvaluationTracing;
import com.travelcanvas.backend.model.service.arrange.ArrangementReplay.Prediction;
import com.travelcanvas.backend.model.service.arrange.ArrangementReplay.Slot;
import com.travelcanvas.backend.model.service.eval.ArrangementDataset.Label;
import com.travelcanvas.backend.model.service.eval.ArrangementDataset.Scenario;

final class ArrangementMetrics {
    enum Axis { REGION, THEME }
    enum Group { ALL, LOCATED, UNLOCATED }

    private final Axis axis;
    private final Group group;
    private int cards;
    private int known;
    private int correct;
    private int wrong;
    private int unclassified;
    private int correctlyUnclassified;
    private int proposals;
    private int rejected;

    /** 미분류로 남긴 카드와 틀린 그룹에 넣은 카드를 구분한다. */
    ArrangementMetrics(Scenario scenario, Prediction prediction, Axis axis, Group group) {
        this.axis = axis;
        this.group = group;
        var labels = scenario.answers().stream().collect(Collectors.toMap(Label::cardId, Function.identity()));
        for (var card : scenario.cards()) {
            var location = card.place() == null ? Group.UNLOCATED : Group.LOCATED;
            if (group != Group.ALL && location != group) {
                continue;
            }
            var label = labels.get(card.cardId());
            String expected = axis == Axis.REGION ? label.region() : label.theme();
            var actual = prediction.result().labels().get(card.cardId()).forAxis(axis.name());
            cards++;
            if (!"UNCLASSIFIED".equals(expected)) {
                known++;
            }
            if ("UNCLASSIFIED".equals(actual.key())) {
                unclassified++;
                if (actual.key().equals(expected)) {
                    correctlyUnclassified++;
                }
            } else if (actual.key().equals(expected)) {
                correct++;
            } else {
                wrong++;
            }

            // 재생기가 요청·중복·키를 검증한 제안 중 운영 분류기의 인용 검사를 통과한 것만 LLM으로 남는다.
            if (prediction.proposals().contains(new Slot(card.cardId(), axis.name()))) {
                proposals++;
                if (!"LLM".equals(actual.origin())) {
                    rejected++;
                }
            }
        }
    }

    private static Double ratio(int count, int total) {
        return total > 0 ? (double) count / total : null;
    }

    private Map<String, Double> scores() {
        var values = new LinkedHashMap<String, Double>();
        values.put("assignment_accuracy", ratio(correct, known));
        values.put("wrong_group_rate", ratio(wrong, cards));
        values.put("coverage", ratio(cards - unclassified, cards));
        return values;
    }

    /** 축별 대표 지표만 보내고 위치별 부분집합은 CSV에만 남긴다. */
    void send(EvaluationTracing tracing, String traceId) {
        if (group == Group.ALL) {
            scores().forEach((name, value) -> {
                if (value != null) {
                    tracing.score(traceId, axis.name().toLowerCase(Locale.ROOT) + "_" + name, value);
                }
            });
        }
    }

    void appendTo(Map<String, Object> fields) {
        fields.put("axis", axis);
        fields.put("location", group);
        fields.put("cards", cards);
        fields.put("known", known);
        fields.put("correct", correct);
        fields.put("wrong", wrong);
        fields.put("assigned", cards - unclassified);
        fields.put("correct_unclassified", correctlyUnclassified);
        fields.put("proposed", proposals);
        fields.put("rejected_evidence", rejected);
        fields.putAll(scores());
        fields.put("unclassified_precision", ratio(correctlyUnclassified, unclassified));
        fields.put("unsupported_evidence_rate", ratio(rejected, proposals));
    }
}
