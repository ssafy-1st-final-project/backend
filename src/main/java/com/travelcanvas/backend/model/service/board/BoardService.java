package com.travelcanvas.backend.model.service.board;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.Set;
import java.util.regex.Pattern;

import com.travelcanvas.backend.exception.BoardException;
import com.travelcanvas.backend.exception.BoardException.Reason;
import com.travelcanvas.backend.exception.CardException;
import com.travelcanvas.backend.model.dao.BoardMapper;
import com.travelcanvas.backend.model.dao.BoardMapper.NewBoard;
import com.travelcanvas.backend.model.dao.BoardMapper.NewCard;
import com.travelcanvas.backend.model.dao.BoardMemberMapper;
import com.travelcanvas.backend.model.dto.board.BoardCardDeletedEvent;
import com.travelcanvas.backend.model.dto.board.BoardCardEvent;
import com.travelcanvas.backend.model.dto.board.BoardCardEvent.Type;
import com.travelcanvas.backend.model.dto.board.BoardDeletedEvent;
import com.travelcanvas.backend.model.dto.board.BoardDetailResponse;
import com.travelcanvas.backend.model.dto.board.BoardInviteLinkResponse;
import com.travelcanvas.backend.model.dto.board.BoardInviteResponse;
import com.travelcanvas.backend.model.dto.board.BoardListResponse;
import com.travelcanvas.backend.model.dto.board.BoardMemberEvent;
import com.travelcanvas.backend.model.dto.board.CreateBoardRequest;
import com.travelcanvas.backend.model.dto.board.CreateBoardResponse;
import com.travelcanvas.backend.model.dto.board.JoinBoardResponse;
import com.travelcanvas.backend.model.dto.card.CreateCardRequest;
import com.travelcanvas.backend.model.dto.card.UpdateCardRequest;
import com.travelcanvas.backend.model.service.ImageService;
import com.travelcanvas.backend.model.service.place.PlaceService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
@RequiredArgsConstructor
public class BoardService {
    private static final int MAX_TITLE_LENGTH = 40;
    private static final int MAX_CARD_DESCRIPTION_LENGTH = 500;
    private static final Set<String> CARD_CATEGORIES = Set.of("관광지", "음식·카페", "체험", "쇼핑", "숙소", "기타");
    private static final int INVITE_TOKEN_BYTES = 16;
    private static final Pattern INVITE_TOKEN = Pattern.compile("[0-9a-f]{32}");
    private static final int MIN_MYSQL_YEAR = 1000;
    private static final int MAX_MYSQL_YEAR = 9999;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final BoardMapper boards;
    private final BoardMemberMapper members;
    private final ImageService images;
    private final PlaceService places;
    private final ApplicationEventPublisher events;

    /** 보드와 생성자 멤버를 함께 저장하고 초대 토큰을 반환한다. */
    @Transactional
    public CreateBoardResponse create(long userId, CreateBoardRequest request) {
        String title = validate(request);
        byte[] token = new byte[INVITE_TOKEN_BYTES];
        RANDOM.nextBytes(token);
        var board = new NewBoard(title, request.startDate(), request.endDate(), request.dayStart(), request.dayEnd(),
                request.lodgingPlaceId(), userId, HexFormat.of().formatHex(token));
        boards.insertBoard(board);
        boards.insertCreator(board.getId(), userId);
        return CreateBoardResponse.builder().boardId(board.getId()).inviteToken(board.getInviteToken()).build();
    }

    /** 초대 화면에 필요한 보드 정보와 현재 계정의 참여 여부를 반환한다. */
    @Transactional(readOnly = true)
    public BoardInviteResponse getInvitation(String inviteToken, Long userId) {
        var invite = boards.findInvitation(requireInviteToken(inviteToken));
        if (invite == null) {
            throw invitationNotFound();
        }
        return BoardInviteResponse.builder()
                .boardId(invite.boardId()).title(invite.title())
                .startDate(invite.startDate()).endDate(invite.endDate())
                .creatorNickname(invite.creatorNickname())
                .alreadyMember(userId != null && isMember(invite.boardId(), userId))
                .build();
    }

    /** 보드 멤버에게 현재 사용할 수 있는 초대 코드만 반환한다. */
    @Transactional(readOnly = true)
    public BoardInviteLinkResponse getInviteLink(long boardId, long userId) {
        requireBoardMembership(boardId, userId);
        String inviteToken = boards.findShareableInviteToken(boardId);
        if (inviteToken == null) {
            throw invitationNotFound();
        }
        return BoardInviteLinkResponse.builder().inviteToken(inviteToken).build();
    }

    /** 보드를 잠가 동시 입장을 순서대로 처리하고 기존 멤버 정보를 재사용한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JoinResult joinByInvite(String inviteToken, long userId) {
        Long boardId = boards.lockInvitedBoard(requireInviteToken(inviteToken));
        if (boardId == null) {
            throw invitationNotFound();
        }
        var membership = boards.findMembership(boardId, userId);
        boolean created = membership == null;
        if (created) {
            // 탈퇴한 멤버의 별칭도 보존하므로 모든 멤버를 기준으로 다음 별칭을 정한다.
            String alias = "M" + boards.nextAliasNumber(boardId);
            if (boards.insertMember(boardId, userId, alias) == 0) {
                throw new BoardException(Reason.UNAUTHENTICATED, "로그인이 필요합니다.");
            }
            membership = boards.findMembership(boardId, userId);
            events.publishEvent(new BoardMemberEvent(boardId, toMemberResponse(membership)));
        }
        var response = JoinBoardResponse.builder()
                .boardId(boardId).memberId(membership.memberId()).role(membership.role())
                .build();
        return new JoinResult(response, created);
    }

    private static String requireInviteToken(String token) {
        if (token == null || !INVITE_TOKEN.matcher(token).matches()) {
            throw invitationNotFound();
        }
        return token;
    }

    private static BoardException invitationNotFound() {
        return new BoardException(Reason.INVITE_NOT_FOUND, "이 초대 링크는 쓸 수 없습니다.");
    }

    public record JoinResult(JoinBoardResponse membership, boolean created) {
    }

    /** 요청자의 보드 멤버 ID로 카드를 저장하고 보드의 최근 수정 시각을 갱신한다. */
    @Transactional
    public BoardDetailResponse.Card addCard(long boardId, long userId, CreateCardRequest request) {
        // 보드 삭제와 같은 잠금을 잡아 비활성 보드에 새 카드가 저장되지 않게 한다.
        if (boards.lockBoard(boardId) == null) {
            throw new CardException(CardException.Reason.NOT_FOUND, "보드를 찾을 수 없습니다.");
        }
        var author = boards.findCardAuthor(boardId, userId);
        if (author == null) {
            throw new CardException(CardException.Reason.NOT_FOUND, "보드를 찾을 수 없습니다.");
        }
        if (author.memberId() == null) {
            throw new CardException(CardException.Reason.BOARD_FORBIDDEN, "보드 참여자만 카드를 추가할 수 있습니다.");
        }
        validateCategory(request.category());
        validateDescription(request.nameDesc());
        validatePlace(request.placeId());
        validateImage(boardId, request.imageId());

        var card = new NewCard(boardId, author.memberId(), request.category(), request.nameDesc(),
                request.imageId(), request.placeId(), request.posX() == null ? 0 : request.posX(),
                request.posY() == null ? 0 : request.posY());
        boards.insertCard(card);
        boards.updateModifiedAt(boardId);
        var savedCard = toCardResponse(boards.findActiveCard(card.getId()));
        events.publishEvent(new BoardCardEvent(Type.CARD_CREATED, boardId, savedCard));
        return savedCard;
    }

    /** 보드 멤버가 현재 버전의 카드 정보나 좌표를 수정하고 새 버전을 받는다. */
    @Transactional
    public BoardDetailResponse.Card updateCard(long cardId, long userId, UpdateCardRequest request) {
        var current = requireActiveCard(cardId);
        if (!Boolean.TRUE.equals(members.isMember(current.boardId(), userId))) {
            throw new CardException(CardException.Reason.BOARD_FORBIDDEN, "보드 참여자만 카드를 수정할 수 있습니다.");
        }
        int version = readInteger(request.version(), "version");
        if (version < 0) {
            throw new CardException(CardException.Reason.INVALID_CARD, "카드 버전은 0 이상이어야 합니다.", "version");
        }
        if (!request.hasChanges()) {
            throw new CardException(CardException.Reason.INVALID_CARD, "수정할 카드 정보를 보내 주세요.");
        }
        if (current.version() != version) {
            throw cardVersionConflict();
        }

        var updated = applyCardChanges(current, request);
        // 후보 저장과 카드 수정이 같은 보드 잠금을 사용해 복사할 시점을 정한다.
        if (boards.lockBoard(current.boardId()) == null) {
            throw cardNotFound();
        }
        // 읽은 뒤 저장할 때까지 다른 요청이 카드를 수정한 경우에도 덮어쓰지 않는다.
        if (boards.updateCard(updated) == 0) {
            throw cardVersionConflict();
        }
        boards.updateModifiedAt(current.boardId());
        var savedCard = toCardResponse(boards.findActiveCard(cardId));
        var eventType = request.hasContentChanges() ? Type.CARD_UPDATED : Type.CARD_MOVED;
        events.publishEvent(new BoardCardEvent(eventType, current.boardId(), savedCard));
        return savedCard;
    }

    /** 원본 카드만 비활성화하고 이미 저장한 후보와 일정은 보존한다. */
    @Transactional
    public void deleteCard(long cardId, long userId) {
        long boardId = requireActiveCard(cardId).boardId();
        if (!isMember(boardId, userId)) {
            throw new CardException(CardException.Reason.BOARD_FORBIDDEN, "보드 참여자만 카드를 삭제할 수 있습니다.");
        }

        // 후보 등록과 카드 수정에 쓰는 보드 잠금을 공유해 저장 순서를 맞춘다.
        if (boards.lockBoard(boardId) == null || boards.deactivateCard(boardId, cardId) == 0) {
            throw cardNotFound();
        }
        boards.updateModifiedAt(boardId);
        events.publishEvent(new BoardCardDeletedEvent(boardId, cardId));
    }

    /** 생성자가 보드와 소속 활성 카드를 비활성화하고 일정 관련 기록은 보존한다. */
    @Transactional
    public void deleteBoard(long boardId, long userId) {
        if (boards.lockBoard(boardId) == null) {
            throw boardNotFound();
        }
        if (boards.deactivateBoard(boardId, userId) == 0) {
            throw new BoardException(Reason.BOARD_FORBIDDEN, "보드 생성자만 보드를 삭제할 수 있습니다.");
        }
        boards.deactivateBoardCards(boardId);
        events.publishEvent(new BoardDeletedEvent(boardId, boards.findDeletionRecipientIds(boardId)));
    }

    private BoardMapper.Card requireActiveCard(long cardId) {
        var card = boards.findActiveCard(cardId);
        if (card == null) {
            throw cardNotFound();
        }
        return card;
    }

    /** 로그인 계정이 만든 보드와 참여한 보드를 최근 수정순으로 조회한다. */
    @Transactional(readOnly = true)
    public BoardListResponse findMyBoards(long userId) {
        var summaries = boards.findMyBoards(userId);
        if (summaries.isEmpty()) return new BoardListResponse(List.of());
        var cards = boards.findPreviewCards(userId).stream().collect(Collectors.groupingBy(BoardMapper.PreviewCard::boardId,
                Collectors.mapping(card -> new BoardListResponse.CardPreview(card.cardId(), card.category(),
                        imageUrl(card.imageId())), Collectors.toList())));
        var members = boards.findPreviewMembers(userId).stream().collect(Collectors.groupingBy(BoardMapper.PreviewMember::boardId,
                Collectors.mapping(member -> new BoardListResponse.MemberPreview(member.memberId(), member.nickname(),
                        member.profileColor()), Collectors.toList())));
        var items = summaries.stream().map(board -> toListItem(board,
                cards.getOrDefault(board.boardId(), List.of()), members.getOrDefault(board.boardId(), List.of()))).toList();
        return BoardListResponse.builder().items(items).build();
    }

    public Long activeCursorMember(long boardId, long userId) {
        return boards.activeCursorMember(boardId, userId);
    }

    /** 실시간 보드 구독을 요청한 계정의 멤버 여부를 확인한다. */
    public boolean isMember(long boardId, long userId) {
        return Boolean.TRUE.equals(members.isMember(boardId, userId));
    }

    /** 요청자가 보드 멤버일 때만 캔버스를 여는 데 필요한 정보를 반환한다. */
    @Transactional(readOnly = true)
    public BoardDetailResponse getDetail(long boardId, long userId) {
        requireBoardMembership(boardId, userId);
        var board = boards.findBoard(boardId);
        if (board == null) {
            throw boardNotFound();
        }
        var boardMembers = boards.findMembers(boardId);
        long myMemberId = boardMembers.stream()
                .filter(member -> Objects.equals(member.userId(), userId))
                .mapToLong(BoardMapper.Member::memberId)
                .findFirst().orElseThrow();
        var cards = boards.findActiveCards(boardId).stream().map(this::toCardResponse).toList();
        return BoardDetailResponse.builder()
                .boardId(board.boardId())
                .title(board.title())
                .region(board.region())
                .startDate(board.startDate())
                .endDate(board.endDate())
                .dayStart(board.dayStart())
                .dayEnd(board.dayEnd())
                .lodgingPlaceId(board.lodgingPlaceId())
                .lodgingName(board.lodgingName())
                .createdAt(board.createdAt())
                .updatedAt(board.updatedAt())
                .myMemberId(myMemberId)
                .members(boardMembers.stream().map(BoardService::toMemberResponse).toList())
                .cards(cards)
                .build();
    }

    private void requireBoardMembership(long boardId, long userId) {
        Boolean member = members.isMember(boardId, userId);
        if (member == null) {
            throw boardNotFound();
        }
        if (!member) {
            throw new BoardException(Reason.BOARD_FORBIDDEN, "보드 참여자만 보드를 열 수 있습니다.");
        }
    }

    private static BoardException boardNotFound() {
        return new BoardException(Reason.NOT_FOUND, "보드를 찾을 수 없습니다.");
    }

    private String validate(CreateBoardRequest request) {
        String title = request.title() == null ? "" : request.title().strip();
        if (title.isEmpty() || title.codePointCount(0, title.length()) > MAX_TITLE_LENGTH) {
            throw new BoardException(Reason.INVALID_TRIP, "보드 이름은 1~40자로 입력해 주세요.", "title");
        }
        if (!isStorableDate(request.startDate())) {
            throw new BoardException(Reason.INVALID_TRIP, "시작일을 확인해 주세요.", "startDate");
        }
        if (!isStorableDate(request.endDate()) || request.endDate().isBefore(request.startDate())) {
            throw new BoardException(Reason.INVALID_TRIP, "종료일은 시작일과 같거나 이후여야 합니다.", "endDate");
        }
        if (!isStorableTime(request.dayStart())) {
            throw new BoardException(Reason.INVALID_TRIP, "시작 시간을 확인해 주세요.", "dayStart");
        }
        if (!isStorableTime(request.dayEnd()) || !request.dayEnd().isAfter(request.dayStart())) {
            throw new BoardException(Reason.INVALID_TRIP, "종료 시간은 시작 시간보다 늦어야 합니다.", "dayEnd");
        }
        if (request.lodgingPlaceId() != null && !boards.isActivePlace(request.lodgingPlaceId())) {
            throw new BoardException(Reason.INVALID_TRIP, "선택한 숙소를 찾을 수 없습니다.", "lodgingPlaceId");
        }
        return title;
    }

    private static boolean isStorableDate(LocalDate date) {
        return date != null && date.getYear() >= MIN_MYSQL_YEAR && date.getYear() <= MAX_MYSQL_YEAR;
    }

    private BoardMapper.CardUpdate applyCardChanges(BoardMapper.Card current, UpdateCardRequest request) {
        String category = current.category();
        if (request.category() != null) {
            category = readText(request.category(), "category");
            validateCategory(category);
        }
        String nameDesc = current.nameDesc();
        if (request.nameDesc() != null) {
            nameDesc = readText(request.nameDesc(), "nameDesc");
            validateDescription(nameDesc);
        }
        String imageId = current.imageId();
        if (request.imageId() != null) {
            imageId = readText(request.imageId(), "imageId");
            validateImage(current.boardId(), imageId);
        }
        Long placeId = current.placeId();
        if (request.placeId() != null) {
            placeId = readPlaceId(request.placeId());
            validatePlace(placeId);
        }
        int posX = request.posX() == null ? current.posX() : readInteger(request.posX(), "posX");
        int posY = request.posY() == null ? current.posY() : readInteger(request.posY(), "posY");
        return new BoardMapper.CardUpdate(current.cardId(), current.boardId(), category, nameDesc, imageId,
                placeId, posX, posY, current.version());
    }

    private static String readText(JsonNode value, String field) {
        if (value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw new CardException(CardException.Reason.INVALID_CARD, "카드 입력 형식을 확인해 주세요.", field);
        }
        return value.stringValue();
    }

    private static int readInteger(JsonNode value, String field) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new CardException(CardException.Reason.INVALID_CARD, "정수 값을 입력해 주세요.", field);
        }
        return value.intValue();
    }

    private static Long readPlaceId(JsonNode value) {
        if (value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new CardException(CardException.Reason.INVALID_CARD, "장소 ID를 확인해 주세요.", "placeId");
        }
        return value.longValue();
    }

    private static CardException cardVersionConflict() {
        return new CardException(CardException.Reason.CARD_VERSION,
                "카드가 먼저 수정되었어요. 최신 정보를 불러온 뒤 다시 시도해 주세요.", "version");
    }

    private static CardException cardNotFound() {
        return new CardException(CardException.Reason.NOT_FOUND, "카드를 찾을 수 없습니다.");
    }

    private static void validateCategory(String category) {
        if (category == null || !CARD_CATEGORIES.contains(category)) {
            throw new CardException(CardException.Reason.CATEGORY_REQUIRED, "카테고리를 골라야 저장됩니다.", "category");
        }
    }

    private static void validateDescription(String nameDesc) {
        if (nameDesc != null && nameDesc.codePointCount(0, nameDesc.length()) > MAX_CARD_DESCRIPTION_LENGTH) {
            throw new CardException(CardException.Reason.INVALID_CARD, "이름·설명을 500자 이하로 입력해 주세요.", "nameDesc");
        }
    }

    private void validatePlace(Long placeId) {
        if (placeId != null && !boards.isActivePlace(placeId)) {
            throw new CardException(CardException.Reason.INVALID_CARD, "선택한 장소를 찾을 수 없습니다.", "placeId");
        }
    }

    private void validateImage(long boardId, String imageId) {
        if (imageId != null && !images.existsInBoard(boardId, imageId)) {
            throw new CardException(CardException.Reason.INVALID_CARD, "이 보드에 업로드한 이미지를 선택해 주세요.", "imageId");
        }
    }

    private static boolean isStorableTime(LocalTime time) {
        return time != null && time.getNano() == 0;
    }

    private static BoardListResponse.Item toListItem(BoardMapper.BoardSummary board,
            List<BoardListResponse.CardPreview> cards, List<BoardListResponse.MemberPreview> members) {
        return BoardListResponse.Item.builder()
                .boardId(board.boardId())
                .title(board.title())
                .startDate(board.startDate())
                .endDate(board.endDate())
                .role(board.role())
                .memberCount(board.memberCount())
                .previewCards(cards)
                .previewMembers(members)
                .confirmed(board.confirmed())
                .updatedAt(board.updatedAt())
                .build();
    }

    private static BoardDetailResponse.Member toMemberResponse(BoardMapper.Member member) {
        return BoardDetailResponse.Member.builder()
                .memberId(member.memberId())
                .nickname(member.nickname())
                .role(member.role())
                .profileColor(member.profileColor())
                .build();
    }

    private static String imageUrl(String imageId) {
        return imageId == null ? null : "/api/v1/images/" + imageId;
    }

    private BoardDetailResponse.Card toCardResponse(BoardMapper.Card card) {
        return BoardDetailResponse.Card.builder()
                .cardId(card.cardId())
                .authorMemberId(card.authorMemberId())
                .category(card.category())
                .nameDesc(card.nameDesc())
                .imageUrl(imageUrl(card.imageId()))
                .placeId(card.placeId())
                .placeName(card.placeName())
                .placeAddress(card.placeAddress())
                .openingHours(card.placeId() == null ? null
                        : places.describeOpeningHours(card.openingHoursRaw(), card.openingHoursJson()))
                .posX(card.posX())
                .posY(card.posY())
                .version(card.version())
                .build();
    }
}
