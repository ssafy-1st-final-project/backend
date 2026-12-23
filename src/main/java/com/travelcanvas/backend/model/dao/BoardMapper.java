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

    Long activeCursorMember(@Param("boardId") long boardId, @Param("userId") long userId);

    void insertBoard(NewBoard board);

    void insertCreator(@Param("boardId") long boardId, @Param("userId") long userId);

    Invitation findInvitation(@Param("inviteToken") String inviteToken);

    String findShareableInviteToken(@Param("boardId") long boardId);

    /** 유효한 초대의 보드를 잠가 입장 요청을 직렬화한다. */
    Long lockInvitedBoard(@Param("inviteToken") String inviteToken);

    Member findMembership(@Param("boardId") long boardId, @Param("userId") long userId);

    int nextAliasNumber(@Param("boardId") long boardId);

    int insertMember(@Param("boardId") long boardId, @Param("userId") long userId, @Param("alias") String alias);

    /** 활성 보드가 없으면 null, 미참여 보드이면 멤버 ID가 없는 결과를 반환한다. */
    CardAuthor findCardAuthor(@Param("boardId") long boardId, @Param("userId") long userId);

    void insertCard(NewCard card);

    void updateModifiedAt(@Param("boardId") long boardId);

    boolean isActivePlace(@Param("placeId") long placeId);

    List<BoardSummary> findMyBoards(@Param("userId") long userId);

    List<PreviewCard> findPreviewCards(@Param("userId") long userId);

    List<PreviewMember> findPreviewMembers(@Param("userId") long userId);

    record PreviewCard(long boardId, long cardId, String category, String imageId) {}

    record PreviewMember(long boardId, long memberId, String nickname, int profileColor) {}

    Board findBoard(@Param("boardId") long boardId);

    List<Member> findMembers(@Param("boardId") long boardId);

    /** 비활성화된 보드에 기록된 활성 계정의 ID를 알림 전송에 사용한다. */
    List<Long> findDeletionRecipientIds(@Param("boardId") long boardId);

    List<Card> findActiveCards(@Param("boardId") long boardId);

    /** 저장 응답과 편집 검증에 사용할 현재 활성 카드를 읽는다. */
    Card findActiveCard(@Param("cardId") long cardId);

    /** 조회한 버전과 일치하는 활성 카드만 갱신하고 버전을 올린다. */
    int updateCard(CardUpdate card);

    /** 활성 카드를 비활성화하고 버전을 올린다. */
    int deactivateCard(@Param("boardId") long boardId, @Param("cardId") long cardId);

    /** 활성 보드를 잠그고 없거나 비활성화된 보드는 null을 반환한다. */
    Long lockBoard(@Param("boardId") long boardId);

    int deactivateBoard(@Param("boardId") long boardId, @Param("userId") long userId);

    /** 아직 활성인 소속 카드에 보드의 비활성화 시각을 기록한다. */
    void deactivateBoardCards(@Param("boardId") long boardId);

    record BoardSummary(long boardId, String title, LocalDate startDate, LocalDate endDate, String role,
                        long memberCount, boolean confirmed, LocalDateTime updatedAt) {
    }

    record Board(long boardId, String title, String region, LocalDate startDate, LocalDate endDate,
                 LocalTime dayStart, LocalTime dayEnd, Long lodgingPlaceId, String lodgingName, LocalDateTime createdAt,
                 LocalDateTime updatedAt) {
    }

    record Member(long memberId, Long userId, String nickname, String role, int profileColor) {
    }

    record Invitation(long boardId, String title, LocalDate startDate, LocalDate endDate, String creatorNickname) {
    }

    record CardAuthor(long boardId, Long memberId) {
    }

    record Card(long cardId, long boardId, long authorMemberId, String category, String nameDesc, String imageId,
                Long placeId, String placeName, String placeAddress, String openingHoursRaw,
                String openingHoursJson, int posX, int posY, int version) {
    }

    record CardUpdate(long cardId, long boardId, String category, String nameDesc, String imageId,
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

    @Getter
    @RequiredArgsConstructor
    class NewCard {
        @Setter private Long id;
        private final long boardId;
        private final long authorMemberId;
        private final String category;
        private final String nameDesc;
        private final String imageId;
        private final Long placeId;
        private final int posX;
        private final int posY;
    }
}
