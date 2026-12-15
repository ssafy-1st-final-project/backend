package com.travelcanvas.backend.model.dao;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BoardMapper {

    void insertBoard(NewBoard board);

    void insertCreator(@Param("boardId") long boardId, @Param("userId") long userId);

    boolean isActivePlace(@Param("placeId") long placeId);

    List<BoardSummary> findMyBoards(@Param("userId") long userId);

    Board findBoard(@Param("boardId") long boardId);

    List<Member> findMembers(@Param("boardId") long boardId);

    List<Card> findActiveCards(@Param("boardId") long boardId);

    record BoardSummary(long boardId, String title, LocalDate startDate, LocalDate endDate, String role,
                        long memberCount, LocalDateTime updatedAt) {
    }

    record Board(long boardId, String title, String region, LocalDate startDate, LocalDate endDate,
                 LocalTime dayStart, LocalTime dayEnd, Long lodgingPlaceId, String lodgingName, LocalDateTime createdAt,
                 LocalDateTime updatedAt) {
    }

    record Member(long memberId, String nickname, String role) {
    }

    record Card(long cardId, long authorMemberId, String category, String nameDesc, String imageId,
                Long placeId, int posX, int posY, int version) {
    }

    @Getter
    @RequiredArgsConstructor
    class NewBoard {
        @Setter private Long id;
        private final String title;
        private final LocalDate startDate;
        private final LocalDate endDate;
        private final LocalTime dayStart;
        private final LocalTime dayEnd;
        private final Long lodgingPlaceId;
        private final long creatorId;
        private final String inviteToken;
    }
}
