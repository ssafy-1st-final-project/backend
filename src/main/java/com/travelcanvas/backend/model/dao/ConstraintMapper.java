package com.travelcanvas.backend.model.dao;

import java.time.LocalDate;
import java.util.List;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ConstraintMapper {
    void insertSet(NewSet selection);

    void insertCandidates(@Param("setId") long setId, @Param("cards") List<Candidate> cards);

    List<Candidate> selectedCards(@Param("boardId") long boardId, @Param("ids") List<Long> ids);

    Long boardForSet(@Param("setId") long setId);

    Long setForConstraint(@Param("id") long id);

    Selection selection(@Param("setId") long setId);

    List<Candidate> candidates(@Param("setId") long setId);

    void deleteGenerated(@Param("setId") long setId);

    void retireEdits(@Param("setId") long setId, @Param("ids") List<Long> ids);

    void insertConditions(@Param("setId") long setId, @Param("items") List<Item> items);

    List<Item> conditions(@Param("setId") long setId);

    void updateCondition(Item item);

    void saveInterpretation(@Param("setId") long setId, @Param("traceId") String traceId,
                            @Param("spanId") String spanId);

    void advanceAfterEdit(@Param("setId") long setId);

    @Getter
    @RequiredArgsConstructor
    class NewSet {
        @Setter private Long id;
        private final long boardId;
        private final long createdBy;
    }

    record Selection(long revision, LocalDate startDate, LocalDate endDate, Long conditionsRevision) {
        public boolean hasCurrentConditions() {
            return conditionsRevision != null && conditionsRevision == revision;
        }
    }

    record Candidate(long cardId, String category, String nameDesc, Long placeId, String placeName) {
        @Override
        public String toString() {
            return "Candidate[cardId=" + cardId + "]";
        }
    }

    record Item(Long constraintId, long cardId, String type, String paramsJson, String sourceSpan,
                String origin, boolean enabled, String originalParamsJson) {
        @AutomapConstructor
        public Item {
        }

        public Item(Long constraintId, long cardId, String type, String paramsJson, String sourceSpan,
                    String origin, boolean enabled) {
            this(constraintId, cardId, type, paramsJson, sourceSpan, origin, enabled, null);
        }

        public boolean isCategoryDuration() {
            return "DURATION".equals(type) && "CATEGORY_RULE".equals(origin);
        }
    }
}
