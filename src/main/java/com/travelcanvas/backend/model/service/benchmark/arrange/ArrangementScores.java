package com.travelcanvas.backend.model.service.benchmark.arrange;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.service.arrange.ArrangementClassifier.Proposal;
import com.travelcanvas.backend.model.service.arrange.JejuRules.Labels;
import com.travelcanvas.backend.model.service.benchmark.BenchmarkResult;
import com.travelcanvas.backend.model.service.benchmark.DevAnswers.Label;

final class ArrangementScores {
    private static final String UNKNOWN = "UNCLASSIFIED";
    private final Map<String, Double> metrics = new LinkedHashMap<>();
    private final Set<String> scores = new HashSet<>();

    /** 두 축 각각에서 전체·위치 있음·위치 없음의 분자와 분모를 따로 남긴다. */
    static BenchmarkResult calculate(List<Card> cards, Map<Long, Labels> actual, Map<Long, Label> expected,
                                     boolean g1, Collection<Proposal> proposals, double elapsed) {
        var ids = cards.stream().map(Card::cardId).collect(Collectors.toSet());
        if (ids.size() != cards.size() || !ids.equals(expected.keySet()) || !ids.equals(actual.keySet())) {
            throw new IllegalArgumentException("정리 채점 대상과 카드 ID가 다릅니다.");
        }
        var result = new ArrangementScores();
        result.metrics.put("arrange_ms", elapsed);
        var located = cards.stream().filter(card -> card.placeId() != null).map(Card::cardId)
                .collect(Collectors.toSet());
        var unlocated = new HashSet<>(ids);
        unlocated.removeAll(located);
        for (String axis : List.of("REGION", "THEME")) {
            String key = axis.toLowerCase(Locale.ROOT) + "_";
            result.group(axis, key, ids, actual, expected);
            result.group(axis, key + "located_", located, actual, expected);
            result.group(axis, key + "unlocated_", unlocated, actual, expected);
            if (g1) {
                var rows = proposals.stream().filter(row -> axis.equals(row.axis())).toList();
                result.evidence(key, rows);
                result.evidence(key + "located_", rows.stream().filter(row -> located.contains(row.cardId())).toList());
                result.evidence(key + "unlocated_", rows.stream()
                        .filter(row -> unlocated.contains(row.cardId())).toList());
            }
        }
        if (g1) {
            result.evidence("", proposals);
        }
        return new BenchmarkResult(result.metrics, result.scores, null);
    }

    private void group(String axis, String key, Set<Long> ids, Map<Long, Labels> actual,
                       Map<Long, Label> expected) {
        int known = 0;
        int classified = 0;
        int correct = 0;
        int unknownCorrect = 0;
        for (long id : ids) {
            var label = expected.get(id);
            String truth = "REGION".equals(axis) ? label.region() : label.theme();
            String prediction = actual.get(id).forAxis(axis).key();
            if (!UNKNOWN.equals(truth)) {
                known++;
            }
            if (!UNKNOWN.equals(prediction)) {
                classified++;
                if (prediction.equals(truth)) {
                    correct++;
                }
            } else if (UNKNOWN.equals(truth)) {
                unknownCorrect++;
            }
        }
        // 미분류로 남긴 누락은 정확도에만 불리하고 잘못 묶은 배정에는 포함되지 않는다.
        metrics.put(key + "total", (double) ids.size());
        metrics.put(key + "known", (double) known);
        metrics.put(key + "classified", (double) classified);
        metrics.put(key + "correct", (double) correct);
        metrics.put(key + "wrong", (double) (classified - correct));
        metrics.put(key + "unknown_correct", (double) unknownCorrect);
        ratio(key + "accuracy", correct, known, true);
        ratio(key + "wrong_rate", classified - correct, ids.size(), true);
        ratio(key + "coverage", classified, ids.size(), true);
        ratio(key + "unclassified_precision", unknownCorrect, ids.size() - classified, false);
    }

    private void evidence(String key, Collection<Proposal> rows) {
        long rejected = rows.stream().filter(Proposal::evidenceRejected).count();
        metrics.put(key + "proposed", (double) rows.size());
        metrics.put(key + "rejected_evidence", (double) rejected);
        String metric = key.isEmpty() ? "unsupported_assignment_rate" : key + "unsupported_evidence_rate";
        ratio(metric, rejected, rows.size(), false);
    }

    private void ratio(String key, long numerator, long denominator, boolean starred) {
        if (denominator > 0) {
            metrics.put(key, (double) numerator / denominator);
            if (starred) {
                scores.add(key);
            }
        }
    }
}
