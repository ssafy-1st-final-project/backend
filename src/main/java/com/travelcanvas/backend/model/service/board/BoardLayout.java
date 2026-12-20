package com.travelcanvas.backend.model.service.board;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.dao.ArrangementMapper.PreviewRow;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse.Group;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse.Item;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse.Point;
import com.travelcanvas.backend.model.service.arrange.JejuRules.Labels;
import org.springframework.stereotype.Component;

@Component
public class BoardLayout {
    private static final int COLUMNS = 3;
    // 캔버스의 폭 220px 카드와 고정 이미지·본문 영역 사이에 여백을 둔다.
    private static final int COLUMN_STEP = 248;
    private static final int ROW_STEP = 292;
    private static final int GROUP_GAP = 80;

    public record Layout(List<Group> groups, List<PreviewRow> rows) {
    }

    /** 허용 목록 순서로 영역을 배치하고 묶음 안에서는 카드 ID 순서를 유지한다. */
    public Layout preview(String axis, List<String> keys, List<Card> cards, Map<Long, Labels> labels) {
        var grouped = new LinkedHashMap<String, List<Card>>();
        keys.forEach(key -> grouped.put(key, new ArrayList<>()));
        for (var card : cards) {
            grouped.get(labels.get(card.cardId()).forAxis(axis).key()).add(card);
        }
        var groups = new ArrayList<Group>();
        var rows = new ArrayList<PreviewRow>();
        int left = 48;
        for (var entry : grouped.entrySet()) {
            var members = entry.getValue();
            if (members.isEmpty()) {
                continue;
            }
            groups.add(Group.builder().key(entry.getKey()).cardCount(members.size()).build());
            for (int i = 0; i < members.size(); i++) {
                var card = members.get(i);
                var label = labels.get(card.cardId());
                var item = Item.builder().cardId(card.cardId()).region(label.region()).theme(label.theme())
                        .from(Point.builder().x(card.posX()).y(card.posY()).build())
                        .to(Point.builder().x(left + i % COLUMNS * COLUMN_STEP).y(96 + i / COLUMNS * ROW_STEP).build())
                        .build();
                rows.add(new PreviewRow(item, card.version()));
            }
            left += Math.min(COLUMNS, members.size()) * COLUMN_STEP + GROUP_GAP;
        }
        return new Layout(groups, rows);
    }
}
