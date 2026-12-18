package com.travelcanvas.backend.model.service.arrange;

import java.util.ArrayList;

import com.travelcanvas.backend.exception.ArrangementException;
import com.travelcanvas.backend.exception.ArrangementException.Reason;
import com.travelcanvas.backend.model.dao.ArrangementMapper;
import com.travelcanvas.backend.model.dao.ArrangementMapper.Preview;
import com.travelcanvas.backend.model.dao.ArrangementMapper.PreviewRow;
import com.travelcanvas.backend.model.dao.BoardMapper;
import com.travelcanvas.backend.model.dao.BoardMemberMapper;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse;
import com.travelcanvas.backend.model.service.board.BoardLayout;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class ArrangementService {
    private final BoardMapper boards;
    private final BoardMemberMapper members;
    private final ArrangementMapper arrangements;
    private final ArrangementClassifier classifier;
    private final JejuRules rules;
    private final BoardLayout boardLayout;
    private final TransactionTemplate transactions;

    /** 모델 호출은 트랜잭션 밖에서 실행한다. 미리보기 저장 시점에는 원래 카드와 버전을 변경하지 않는다. */
    public ArrangementResponse preview(long boardId, long userId, String axis) {
        requireMember(boardId, userId);
        if (!JejuRules.REGION.equals(axis) && !JejuRules.THEME.equals(axis)) {
            throw new ArrangementException(Reason.INVALID_AXIS);
        }
        var cards = arrangements.findActiveCards(boardId);
        if (cards.isEmpty()) {
            throw new ArrangementException(Reason.NO_CARDS);
        }
        var result = classifier.classify(boardId, cards);
        var keys = new ArrayList<>(rules.options(axis).keySet());
        keys.add(JejuRules.UNKNOWN);
        var layout = boardLayout.preview(axis, keys, cards, result.labels());
        var preview = new Preview(boardId, userId, axis, result.mode(), result.model(), result.hash());
        transactions.executeWithoutResult(status -> {
            // 모델 응답을 기다리던 중 보드가 삭제됐는지 확인하고 저장이 끝날 때까지 보드를 잠근다.
            if (boards.lockBoard(boardId) == null) {
                throw new ArrangementException(Reason.NOT_FOUND);
            }
            requireMember(boardId, userId);
            arrangements.insertPreview(preview);
            arrangements.insertItems(preview.getId(), layout.rows());
        });
        return ArrangementResponse.builder().arrangementId(preview.getId()).axis(axis).mode(result.mode())
                .status("PREVIEW").groups(layout.groups()).items(layout.rows().stream().map(PreviewRow::item).toList())
                .build();
    }

    private void requireMember(long boardId, long userId) {
        Boolean member = members.isMember(boardId, userId);
        if (member == null) {
            throw new ArrangementException(Reason.NOT_FOUND);
        }
        if (!member) {
            throw new ArrangementException(Reason.BOARD_FORBIDDEN);
        }
    }
}
