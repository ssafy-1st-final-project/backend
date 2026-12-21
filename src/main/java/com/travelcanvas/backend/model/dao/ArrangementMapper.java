package com.travelcanvas.backend.model.dao;

import java.util.List;

import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse.Item;
import com.travelcanvas.backend.model.dto.board.BoardCardsMovedEvent.Move;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ArrangementMapper {
    List<Card> findActiveCards(@Param("boardId") long boardId);

    List<SavedLabels> findPreviewLabels(@Param("id") long id, @Param("boardId") long boardId,
                                        @Param("userId") long userId, @Param("axis") String axis);

    void insertPreview(Preview preview);

    void insertItems(@Param("id") long id, @Param("rows") List<PreviewRow> rows);

    ApplyTarget findApplyTarget(@Param("id") long id);

    int markApplied(@Param("id") long id);

    void markSkippedItems(@Param("id") long id, @Param("boardId") long boardId);

    List<Long> findSkippedCardIds(@Param("id") long id);

    List<Move> findApplicableMoves(@Param("id") long id);

    int applyMoves(@Param("id") long id, @Param("boardId") long boardId);

    record ApplyTarget(long boardId, long requestedBy) {
    }

    record SavedLabels(long cardId, int cardVersion, String regionKey, String regionOrigin, String regionSpan,
                       String themeKey, String themeOrigin, String themeSpan, String model, String promptHash,
                       String fallbackReason) {
    }

    record Card(long cardId, String category, String nameDesc, Long placeId, String placeName, String address,
                String lclsCode, String contentTypeId, int posX, int posY, int version) {
    }

    @Getter
    @RequiredArgsConstructor
    class Preview {
        @Setter private Long id;
        private final long boardId;
        private final long requestedBy;
        private final String axis;
        private final String mode;
        private final String model;
        private final String promptHash;
        private final String fallbackReason;
    }

    record PreviewRow(Item item, int version) {
    }
}
