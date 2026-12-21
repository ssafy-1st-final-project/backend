package com.travelcanvas.backend.model.service.arrange;

import java.util.ArrayList;
import java.util.List;

import com.travelcanvas.backend.exception.ArrangementException;
import com.travelcanvas.backend.exception.ArrangementException.Reason;
import com.travelcanvas.backend.model.dao.ArrangementMapper;
import com.travelcanvas.backend.model.dao.ArrangementMapper.Card;
import com.travelcanvas.backend.model.dao.ArrangementMapper.Preview;
import com.travelcanvas.backend.model.dao.ArrangementMapper.PreviewRow;
import com.travelcanvas.backend.model.dao.BoardMapper;
import com.travelcanvas.backend.model.dao.BoardMemberMapper;
import com.travelcanvas.backend.model.dto.arrange.ArrangementApplyResponse;
import com.travelcanvas.backend.model.dto.arrange.ArrangementRequest;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse;
import com.travelcanvas.backend.model.dto.board.BoardCardsMovedEvent;
import com.travelcanvas.backend.model.service.board.BoardLayout;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class ArrangementService {
    private final BoardMapper boards;
    private final BoardMemberMapper members;
    private final ArrangementMapper arrangements;
    private final ArrangementClassifier classifier;
    private final AiTracing tracing;
    private final JejuRules rules;
    private final BoardLayout boardLayout;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;

    /** 모델 호출은 트랜잭션 밖에서 실행한다. 미리보기 저장 시점에는 원래 카드와 버전을 변경하지 않는다. */
    public ArrangementResponse preview(long boardId, long userId, ArrangementRequest request) {
        requireMember(boardId, userId);
        String axis = request.axis();
        if (!JejuRules.REGION.equals(axis) && !JejuRules.THEME.equals(axis)) {
            throw new ArrangementException(Reason.INVALID_AXIS);
        }
        var cards = arrangements.findActiveCards(boardId);
        if (cards.isEmpty()) {
            throw new ArrangementException(Reason.NO_CARDS);
        }
        var trace = tracing.start("arrange");
        try {
            var sourceId = request.sourceArrangementId();
            var saved = sourceId == null ? List.<ArrangementMapper.SavedLabels>of()
                    : arrangements.findPreviewLabels(sourceId, boardId, userId, axis);
            var result = classifier.reuse(cards, saved).orElseGet(() -> classifier.classify(boardId, cards, trace));
            var response = savePreview(boardId, userId, axis, cards, result);
            trace.outcome(result.mode());
            return response;
        } catch (RuntimeException failure) {
            trace.fail();
            trace.outcome(failure instanceof ArrangementException error ? error.getReason().name() : "FAILED");
            throw failure;
        } finally {
            trace.close();
        }
    }

    /** 배치 계산을 마친 뒤 저장 트랜잭션에서 보드 상태와 권한을 다시 검사한다. */
    private ArrangementResponse savePreview(long boardId, long userId, String axis, List<Card> cards,
                                            ArrangementClassifier.Result result) {
        var keys = new ArrayList<>(rules.options(axis).keySet());
        keys.add(JejuRules.UNKNOWN);
        var layout = boardLayout.preview(axis, keys, cards, result.labels());
        var preview = new Preview(boardId, userId, axis, result.mode(), result.model(), result.hash(), result.reason());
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
                .reason(result.reason())
                .status("PREVIEW").groups(layout.groups()).items(layout.rows().stream().map(PreviewRow::item).toList())
                .build();
    }

    /** 기존 카드 변경과 잠금을 공유해 미리보기 버전이 일치하는 카드만 한 번에 옮긴다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ArrangementApplyResponse apply(long arrangementId, long userId) {
        var target = arrangements.findApplyTarget(arrangementId);
        if (target == null || boards.lockBoard(target.boardId()) == null) {
            throw new ArrangementException(Reason.ARRANGEMENT_NOT_FOUND);
        }
        long boardId = target.boardId();
        var member = boards.findMembership(boardId, userId);
        if (member == null || target.requestedBy() != userId) {
            throw new ArrangementException(Reason.BOARD_FORBIDDEN);
        }
        if (arrangements.markApplied(arrangementId) == 0) {
            throw new ArrangementException(Reason.ARRANGEMENT_STALE);
        }
        arrangements.markSkippedItems(arrangementId, boardId);
        var skipped = arrangements.findSkippedCardIds(arrangementId);
        var moves = arrangements.findApplicableMoves(arrangementId);
        if (!moves.isEmpty()) {
            if (arrangements.applyMoves(arrangementId, boardId) != moves.size()) {
                throw new IllegalStateException("정리 중 카드 좌표가 바뀌어 일괄 이동을 취소했습니다.");
            }
            boards.updateModifiedAt(boardId);
            events.publishEvent(new BoardCardsMovedEvent(boardId, arrangementId, member.memberId(), moves));
        }
        return ArrangementApplyResponse.builder().arrangementId(arrangementId).status("APPLIED")
                .movedCount(moves.size()).skippedCount(skipped.size()).skippedCardIds(skipped).build();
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
