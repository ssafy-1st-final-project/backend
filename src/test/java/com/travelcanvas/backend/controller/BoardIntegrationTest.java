package com.travelcanvas.backend.controller;

import java.time.LocalDateTime;
import java.util.List;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.dto.board.BoardDetailResponse;
import com.travelcanvas.backend.model.dto.board.CreateBoardResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test-db"})
@Transactional
class BoardIntegrationTest {
    private static final String BOARDS = "/api/v1/boards";
    private static final String DETAIL = "/api/v1/boards/{boardId}";
    private static final String MY_BOARDS = "/api/v1/me/boards";
    private static final String INVITE = "/api/v1/invites/{inviteToken}";
    private static final String JOIN = INVITE + "/members";
    private static final String PLACES = "/api/v1/places";
    private static final String TRIP = """
            {
              "title": "  우리 셋 제주  ",
              "startDate": "2027-01-15",
              "endDate": "2027-01-15",
              "dayStart": "09:00",
              "dayEnd": "18:00"
            }
            """;

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;

    @BeforeEach
    void prepare() {
        jdbc.update("""
                INSERT INTO user_account (user_id, provider, provider_user_id, nickname, onboarded, deleted_at)
                VALUES (601, 'KAKAO', 'board-601', '생성자', TRUE, NULL),
                       (602, 'KAKAO', 'board-602', '동행', TRUE, NULL),
                       (603, 'KAKAO', 'board-603', '가입 전', FALSE, NULL),
                       (604, 'KAKAO', 'board-604', '이전 이름', TRUE, CURRENT_TIMESTAMP),
                       (605, 'KAKAO', 'board-605', '다른 사람', TRUE, NULL)
                """);
        jdbc.update("""
                INSERT INTO place (place_id, external_id, name, address, content_type_id, lat, lng, deactivated_at)
                VALUES (611, 'board-place-611', '제주 숙소', '제주시 애월읍', '32', 33.5, 126.5, NULL),
                       (612, 'board-place-612', '이전 숙소', '제주시 애월읍', '32', 33.5, 126.5, CURRENT_TIMESTAMP),
                       (613, 'board-place-613', '제주 식당', '제주시 애월읍', '39', 33.5, 126.5, NULL)
                """);
    }

    @Test
    void createsBoardWithLodgingFoundByNameOrAddressAndKeepsItsNameAfterDeactivation() throws Exception {
        var creator = session(601);
        mvc.perform(get(PLACES)).andExpect(status().isUnauthorized());
        mvc.perform(get(PLACES).session(session(603))).andExpect(status().isForbidden());
        mvc.perform(get(PLACES).param("keyword", "제주시 애월").session(creator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2));
        mvc.perform(get(PLACES).param("keyword", "제주숙소").param("contentTypeId", "32").session(creator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].name").value("제주 숙소"));
        mvc.perform(get(PLACES).param("keyword", "%").session(creator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        var results = mvc.perform(get(PLACES).param("keyword", "제주시 애월").param("contentTypeId", "32").session(creator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].address").value("제주시 애월읍"))
                .andReturn().getResponse();
        long placeId = json.readTree(results.getContentAsByteArray()).path("items").path(0).path("placeId").asLong();
        var response = create(creator, withLodging(placeId)).andExpect(status().isCreated()).andReturn().getResponse();
        long boardId = json.readValue(response.getContentAsByteArray(), CreateBoardResponse.class).boardId();
        assertThat(jdbc.queryForObject("SELECT lodging_place_id FROM board WHERE board_id = ?", Long.class, boardId))
                .isEqualTo(placeId);

        jdbc.update("UPDATE place SET deactivated_at = CURRENT_TIMESTAMP WHERE place_id = ?", placeId);
        mvc.perform(get(PLACES).param("contentTypeId", "32").session(creator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(DETAIL, boardId).session(creator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lodgingPlaceId").value(placeId))
                .andExpect(jsonPath("$.lodgingName").value("제주 숙소"));
    }

    @Test
    void createsBoardAndCreatorAndReturnsItThroughBothReads() throws Exception {
        var creator = session(601);
        var response = create(creator, TRIP)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.inviteToken", matchesPattern("[0-9a-f]{32}")))
                .andReturn().getResponse();
        var created = json.readValue(response.getContentAsByteArray(), CreateBoardResponse.class);
        long boardId = created.boardId();
        assertThat(response.getHeader("Location")).isEqualTo(BOARDS + "/" + boardId);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM board b JOIN member m ON m.board_id = b.board_id
                WHERE b.board_id = ? AND b.invite_token = ? AND b.created_by_user_id = 601
                  AND m.user_id = 601 AND m.is_creator = TRUE AND m.alias = 'M1'
                """, Long.class, boardId, created.inviteToken())).isOne();

        mvc.perform(get(MY_BOARDS).session(creator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].boardId").value(boardId))
                .andExpect(jsonPath("$.items[0].title").value("우리 셋 제주"))
                .andExpect(jsonPath("$.items[0].role").value("CREATOR"))
                .andExpect(jsonPath("$.items[0].memberCount").value(1))
                .andExpect(jsonPath("$.items[0].confirmed").value(false))
                .andExpect(jsonPath("$.items[0].updatedAt").isString())
                .andExpect(jsonPath("$.items[0].inviteToken").doesNotExist());
        mvc.perform(get(DETAIL, boardId).session(creator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.region").value("JEJU"))
                .andExpect(jsonPath("$.startDate").value("2027-01-15"))
                .andExpect(jsonPath("$.endDate").value("2027-01-15"))
                .andExpect(jsonPath("$.myMemberId").isNumber())
                .andExpect(jsonPath("$.members[0].nickname").value("생성자"))
                .andExpect(jsonPath("$.members[0].role").value("CREATOR"))
                .andExpect(jsonPath("$.cards").isEmpty());
        create(creator, TRIP).andExpect(status().isCreated())
                .andExpect(jsonPath("$.inviteToken").value(not(created.inviteToken())));
    }

    @Test
    void sharesTheExistingInviteOnlyWithBoardMembers() throws Exception {
        var creator = session(601);
        var invitee = session(602);
        var response = create(creator, TRIP).andExpect(status().isCreated()).andReturn().getResponse();
        var created = json.readValue(response.getContentAsByteArray(), CreateBoardResponse.class);
        var sharePath = DETAIL + "/invite";
        long boardId = created.boardId();

        mvc.perform(get(sharePath, boardId)).andExpect(status().isUnauthorized());
        mvc.perform(get(sharePath, boardId).session(invitee))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_BOARD_FORBIDDEN"));
        mvc.perform(get(sharePath, boardId).session(creator))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.inviteToken").value(created.inviteToken()));

        join(invitee, created.inviteToken()).andExpect(status().isCreated());
        mvc.perform(get(sharePath, boardId).session(invitee))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inviteToken").value(created.inviteToken()));
        mvc.perform(get(DETAIL, boardId).session(invitee))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inviteToken").doesNotExist())
                .andExpect(jsonPath("$.members[1].userId").doesNotExist());
    }

    @Test
    void returnsOnlyMyBoardsSortedByUpdateWithActiveMemberCounts() throws Exception {
        long mine = createBoardWithLodging(601);
        long joined = createBoardWithLodging(602);
        createBoardWithLodging(605);
        jdbc.update("""
                INSERT INTO member (board_id, user_id, alias)
                VALUES (?, 601, 'M2'), (?, 604, 'M3')
                """, joined, joined);
        jdbc.update("UPDATE board SET updated_at = '2027-02-01 12:00:00' WHERE board_id = ?", mine);
        jdbc.update("UPDATE board SET updated_at = '2027-01-01 12:00:00' WHERE board_id = ?", joined);
        mvc.perform(get(MY_BOARDS).session(session(601)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].boardId").value(mine))
                .andExpect(jsonPath("$.items[0].role").value("CREATOR"))
                .andExpect(jsonPath("$.items[1].boardId").value(joined))
                .andExpect(jsonPath("$.items[1].role").value("MEMBER"))
                .andExpect(jsonPath("$.items[1].memberCount").value(2));
    }

    @Test
    void returnsOnlyActiveCardsAndHidesWithdrawnAuthorsOldNickname() throws Exception {
        long boardId = createBoardWithLodging(601);
        jdbc.update("""
                INSERT INTO member (member_id, board_id, user_id, alias)
                VALUES (621, ?, 602, 'M2'), (622, ?, 604, 'M3')
                """, boardId, boardId);
        jdbc.update("""
                INSERT INTO card (card_id, board_id, author_member_id, category, name_desc, image_path, place_id,
                                  pos_x, pos_y, version, deactivated_at)
                VALUES (631, ?, 622, '관광지', '바닷가', 'image-fixture', 611, 12, 34, 2, NULL),
                       (632, ?, 621, '기타', NULL, NULL, NULL, 0, 0, 0, CURRENT_TIMESTAMP),
                       (633, ?, 621, '체험', NULL, NULL, NULL, 0, 0, 0, NULL)
                """, boardId, boardId, boardId);
        mvc.perform(get(MY_BOARDS).session(session(602))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].previewCards.length()").value(2))
                .andExpect(jsonPath("$.items[0].previewCards[0].cardId").value(633))
                .andExpect(jsonPath("$.items[0].previewCards[1].imageUrl").value("/api/v1/images/image-fixture"))
                .andExpect(jsonPath("$.items[0].previewMembers.length()").value(2))
                .andExpect(jsonPath("$.items[0].previewMembers[0].profileColor").isNumber());
        var response = mvc.perform(get(DETAIL, boardId).session(session(602)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lodgingPlaceId").value(611))
                .andExpect(jsonPath("$.cards.length()").value(2))
                .andExpect(jsonPath("$.cards[0].cardId").value(631))
                .andExpect(jsonPath("$.cards[0].authorMemberId").value(622))
                .andExpect(jsonPath("$.cards[0].imageUrl").value("/api/v1/images/image-fixture"))
                .andExpect(jsonPath("$.cards[0].posX").value(12))
                .andExpect(jsonPath("$.cards[0].version").value(2))
                .andExpect(jsonPath("$.cards[1].cardId").value(633))
                .andExpect(jsonPath("$.cards[1].imageUrl").doesNotExist())
                .andReturn().getResponse();
        var detail = json.readValue(response.getContentAsByteArray(), BoardDetailResponse.class);
        assertThat(detail.members()).filteredOn(member -> member.memberId() == 622)
                .extracting(BoardDetailResponse.Member::nickname).containsExactly("탈퇴한 사용자");
    }

    @Test
    void distinguishesInvalidSessionsNonMembersAndMissingBoards() throws Exception {
        long boardId = createBoardWithLodging(601);
        mvc.perform(get(MY_BOARDS)).andExpect(status().isUnauthorized());
        mvc.perform(get(DETAIL, boardId)).andExpect(status().isUnauthorized());
        mvc.perform(get(MY_BOARDS).session(session(605)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(DETAIL, boardId).session(session(605))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_BOARD_FORBIDDEN"));
        mvc.perform(get(DETAIL, Long.MAX_VALUE).session(session(605))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_NOT_FOUND"));
        mvc.perform(post(BOARDS).session(session(601)).contentType(MediaType.APPLICATION_JSON).content(TRIP))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_CSRF_INVALID"));
        create(session(603), TRIP).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_ONBOARDING_REQUIRED"));
    }

    @Test
    void onlyTheCreatorCanDeleteAnActiveBoardWithCsrf() throws Exception {
        long boardId = createBoardWithLodging(601);
        jdbc.update("INSERT INTO member (board_id, user_id, alias) VALUES (?, 602, 'M2')", boardId);

        deleteBoard(new MockHttpSession(), boardId).andExpect(status().isUnauthorized());
        mvc.perform(delete(DETAIL, boardId).session(session(601)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_CSRF_INVALID"));
        for (long userId : List.of(602L, 605L)) {
            deleteBoard(session(userId), boardId)
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_BOARD_FORBIDDEN"));
        }
        deleteBoard(session(601), Long.MAX_VALUE)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ERR_NOT_FOUND"));
        mvc.perform(get(DETAIL, boardId).session(session(601))).andExpect(status().isOk());
    }

    @Test
    void deactivatesBoardAndActiveCardsAndPreservesTheirRecords() throws Exception {
        var creator = session(601);
        var member = session(602);
        var response = create(creator, TRIP).andExpect(status().isCreated()).andReturn().getResponse();
        var created = json.readValue(response.getContentAsByteArray(), CreateBoardResponse.class);
        long boardId = created.boardId();
        long otherBoard = createBoardWithLodging(601);
        var oldDeletion = LocalDateTime.of(2026, 1, 15, 12, 0);
        join(member, created.inviteToken()).andExpect(status().isCreated());
        jdbc.update("""
                INSERT INTO card (card_id, board_id, author_member_id, category, name_desc, pos_x, pos_y, version)
                SELECT 631, board_id, member_id, '기타', '유지할 카드 정보', 0, 0, 2
                FROM member WHERE board_id = ? AND user_id = 601
                """, boardId);
        jdbc.update("""
                INSERT INTO card (card_id, board_id, author_member_id, category, pos_x, pos_y, version, deactivated_at)
                SELECT 632, board_id, member_id, '기타', 0, 0, 5, ? FROM member WHERE board_id = ? AND user_id = 602
                """, oldDeletion, boardId);
        jdbc.update("""
                INSERT INTO card (card_id, board_id, author_member_id, category, pos_x, pos_y, version)
                SELECT 633, board_id, member_id, '기타', 0, 0, 0 FROM member WHERE board_id = ? AND user_id = 601
                """, boardId);
        jdbc.update("INSERT INTO candidate_set (candidate_set_id, board_id, created_by) VALUES (641, ?, 601)", boardId);
        jdbc.update("""
                INSERT INTO candidate_item (candidate_set_id, card_id, category, name_desc)
                SELECT 641, card_id, category, name_desc FROM card WHERE card_id = 631
                """);
        jdbc.update("""
                INSERT INTO constraint_item (candidate_set_id, card_id, type, params_json, origin)
                VALUES (641, 631, 'DURATION', '{"minutes":30}', 'USER')
                """);

        deleteBoard(creator, boardId).andExpect(status().isNoContent());
        mvc.perform(get(MY_BOARDS).session(creator))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].boardId").value(otherBoard));
        mvc.perform(get(MY_BOARDS).session(member)).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(DETAIL, boardId).session(member))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ERR_NOT_FOUND"));
        mvc.perform(get(DETAIL + "/invite", boardId).session(creator)).andExpect(status().isNotFound());
        mvc.perform(get(INVITE, created.inviteToken())).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_INVITE_NOT_FOUND"));
        join(member, created.inviteToken()).andExpect(status().isNotFound());
        deleteBoard(creator, boardId).andExpect(status().isNotFound());
        var csrf = csrf(creator);
        mvc.perform(post(DETAIL + "/cards", boardId).session(creator).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"category\":\"기타\"}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ERR_NOT_FOUND"));
        mvc.perform(post("/api/v1/candidate-sets/{id}/constraints", 641L)
                        .session(creator).header(csrf.headerName(), csrf.token()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/images/{id}", boardId + "-00000000-0000-0000-0000-000000000000.png").session(member))
                .andExpect(status().isNotFound());

        var deletedAt = jdbc.queryForObject("SELECT deactivated_at FROM board WHERE board_id = ?",
                LocalDateTime.class, boardId);
        assertThat(deletedAt).isNotNull();
        assertThat(jdbc.queryForList("SELECT deactivated_at FROM card WHERE board_id = ? ORDER BY card_id",
                LocalDateTime.class, boardId)).containsExactly(deletedAt, oldDeletion, deletedAt);
        assertThat(jdbc.queryForList("SELECT version FROM card WHERE board_id = ? ORDER BY card_id",
                Integer.class, boardId)).containsExactly(3, 5, 1);
        assertThat(jdbc.queryForObject("SELECT name_desc FROM card WHERE card_id = 631", String.class))
                .isEqualTo("유지할 카드 정보");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE board_id = ?", Long.class, boardId))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT revision FROM candidate_set WHERE candidate_set_id = 641", Long.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT card_id FROM candidate_item WHERE candidate_set_id = 641", Long.class))
                .isEqualTo(631L);
        assertThat(jdbc.queryForObject("SELECT origin FROM constraint_item WHERE candidate_set_id = 641", String.class))
                .isEqualTo("USER");
    }

    @Test
    void readsAndJoinsInvitesWithoutConfiguredExpiryAfterFiveMinutes() throws Exception {
        var response = create(session(601), TRIP).andExpect(status().isCreated()).andReturn().getResponse();
        var created = json.readValue(response.getContentAsByteArray(), CreateBoardResponse.class);
        assertThat(jdbc.queryForObject("SELECT invite_expires_at IS NULL FROM board WHERE board_id = ?",
                Boolean.class, created.boardId())).isTrue();
        jdbc.update("""
                UPDATE board SET created_at = CURRENT_TIMESTAMP - INTERVAL '10' MINUTE WHERE board_id = ?
                """, created.boardId());

        mvc.perform(get(INVITE, created.inviteToken()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.boardId").value(created.boardId()))
                .andExpect(jsonPath("$.title").value("우리 셋 제주"))
                .andExpect(jsonPath("$.startDate").value("2027-01-15"))
                .andExpect(jsonPath("$.endDate").value("2027-01-15"))
                .andExpect(jsonPath("$.creatorNickname").value("생성자"))
                .andExpect(jsonPath("$.alreadyMember").value(false))
                .andExpect(jsonPath("$.inviteToken").doesNotExist())
                .andExpect(jsonPath("$.members").doesNotExist())
                .andExpect(jsonPath("$.cards").doesNotExist());
        mvc.perform(get(INVITE, created.inviteToken()).session(session(601)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.alreadyMember").value(true));
        join(session(601), created.inviteToken()).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("CREATOR"));
        join(session(602), created.inviteToken()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("MEMBER"));
        mvc.perform(get(INVITE, "invalid-invite")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_INVITE_NOT_FOUND"));
    }

    @Test
    void rejectsExpiredAndUnknownInvitesAndRequiresAuthenticatedOnboardedSessionWithCsrfToJoin() throws Exception {
        var response = create(session(601), TRIP).andExpect(status().isCreated()).andReturn().getResponse();
        var created = json.readValue(response.getContentAsByteArray(), CreateBoardResponse.class);
        var token = created.inviteToken();

        join(new MockHttpSession(), token).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ERR_UNAUTHENTICATED"));
        join(session(603), token).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_ONBOARDING_REQUIRED"));
        mvc.perform(post(JOIN, token).session(session(602))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_CSRF_INVALID"));
        String unknownToken = (token.startsWith("0") ? "1" : "0") + token.substring(1);
        join(session(602), unknownToken).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_INVITE_NOT_FOUND"));

        jdbc.update("""
                UPDATE board SET invite_expires_at = CURRENT_TIMESTAMP - INTERVAL '1' SECOND WHERE board_id = ?
                """, created.boardId());
        mvc.perform(get(INVITE, token)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_INVITE_NOT_FOUND"));
        mvc.perform(get(DETAIL + "/invite", created.boardId()).session(session(601)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_INVITE_NOT_FOUND"));
        join(session(602), token).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_INVITE_NOT_FOUND"));
        mvc.perform(get(DETAIL, created.boardId()).session(session(601))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE board_id = ?", Long.class, created.boardId()))
                .isOne();
    }

    @Test
    void rejectsInvalidTripFieldsAndMalformedDatesWithoutSaving() throws Exception {
        var creator = session(601);
        invalid(creator, TRIP.replace("  우리 셋 제주  ", "  "), "title");
        invalid(creator, TRIP.replace("  우리 셋 제주  ", "제".repeat(41)), "title");
        invalid(creator, TRIP.replace("\"startDate\": \"2027-01-15\",", ""), "startDate");
        invalid(creator, TRIP.replace("\"endDate\": \"2027-01-15\"", "\"endDate\": \"2027-01-14\""), "endDate");
        invalid(creator, TRIP.replace("\"dayStart\": \"09:00\",", ""), "dayStart");
        invalid(creator, TRIP.replace("18:00", "09:00"), "dayEnd");
        invalid(creator, withLodging(612), "lodgingPlaceId");
        invalid(creator, withLodging(699), "lodgingPlaceId");
        create(creator, TRIP.replace("2027-01-15", "2027-13-15"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("ERR_INVALID_TRIP"));
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM board WHERE created_by_user_id = 601
                """, Long.class)).isZero();
    }

    private long createBoardWithLodging(long userId) throws Exception {
        var response = create(session(userId), withLodging(611))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andReturn().getResponse();
        return json.readValue(response.getContentAsByteArray(), CreateBoardResponse.class).boardId();
    }

    private String withLodging(long placeId) {
        return TRIP.replace("\"18:00\"", "\"18:00\", \"lodgingPlaceId\": " + placeId);
    }

    private void invalid(MockHttpSession session, String body, String field) throws Exception {
        create(session, body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_INVALID_TRIP")).andExpect(jsonPath("$.field").value(field));
    }

    private ResultActions create(MockHttpSession session, String body) throws Exception {
        var csrf = csrf(session);
        return mvc.perform(post(BOARDS).session(session).header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions join(MockHttpSession session, String inviteToken) throws Exception {
        var csrf = csrf(session);
        return mvc.perform(post(JOIN, inviteToken).session(session).header(csrf.headerName(), csrf.token()));
    }

    private ResultActions deleteBoard(MockHttpSession session, long boardId) throws Exception {
        var csrf = csrf(session);
        return mvc.perform(delete(DETAIL, boardId).session(session).header(csrf.headerName(), csrf.token()));
    }

    private CsrfResponse csrf(MockHttpSession session) throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf").session(session))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readValue(response.getContentAsByteArray(), CsrfResponse.class);
    }

    private static MockHttpSession session(long userId) {
        var session = new MockHttpSession();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(userId, "검수 계정"), null, List.of());
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(authentication));
        return session;
    }
}
