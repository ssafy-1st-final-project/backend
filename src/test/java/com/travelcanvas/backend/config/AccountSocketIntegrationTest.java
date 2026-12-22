package com.travelcanvas.backend.config;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.dto.auth.RegisterRequest;
import com.travelcanvas.backend.model.dto.auth.WithdrawRequest;
import com.travelcanvas.backend.model.dto.board.CreateBoardRequest;
import com.travelcanvas.backend.model.dto.board.CreateBoardResponse;
import com.travelcanvas.backend.model.dto.board.JoinBoardResponse;
import com.travelcanvas.backend.model.dto.card.CreateCardRequest;
import com.travelcanvas.backend.model.service.AuthService;
import com.travelcanvas.backend.model.service.board.BoardService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.support.GenericMessage;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({"local", "test-db"})
class AccountSocketIntegrationTest {
    private static final String PASSWORD = "socket-test-password";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    @Value("${local.server.port}") private int port;
    @Autowired private AuthService auth;
    @Autowired private BoardService boards;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private SimpleBrokerMessageHandler broker;
    @Autowired private TransactionTemplate transactions;

    @Test
    void logoutClosesOneSessionAndWithdrawalClosesEveryRemainingSession() throws Exception {
        register("socket_user");
        try (var first = browser(); var second = browser()) {
            login(first, "socket_user");
            login(second, "socket_user");
            var firstSocket = connect(first);
            var secondSocket = connect(second);
            assertThat(change(first, "POST", "/logout", "application/x-www-form-urlencoded", "").statusCode())
                    .isEqualTo(204);
            assertThat(firstSocket.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
            assertThat(secondSocket.closed).isNotDone();

            login(first, "socket_user");
            var reopened = connect(first);
            var request = WithdrawRequest.builder().currentPassword(PASSWORD).build();
            assertThat(change(second, "DELETE", "/me", "application/json", json.writeValueAsString(request))
                    .statusCode()).isEqualTo(204);
            assertThat(secondSocket.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
            assertThat(reopened.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
            assertThat(get(first, "/me").statusCode()).isEqualTo(401);
            assertThat(get(second, "/me").statusCode()).isEqualTo(401);
        }
    }

    @Test
    void requiresLoginAndSameOriginForUpgrade() throws Exception {
        register("socket_handshake");
        try (var client = browser()) {
            assertThat(upgradeStatus(client, origin())).isEqualTo(401);
            login(client, "socket_handshake");
            assertThat(upgradeStatus(client, "https://other.example")).isEqualTo(403);
        }
    }

    @Test
    void deniesConnectWithoutTheCurrentSessionsCsrfToken() throws Exception {
        register("socket_csrf");
        try (var client = browser(); var other = browser()) {
            login(client, "socket_csrf");
            login(other, "socket_csrf");
            try (var missing = open(client, origin()); var mismatch = open(client, origin())) {
                missing.send(connectFrame(null));
                missing.expectErrorAndClose();
                mismatch.send(connectFrame(csrf(other)));
                mismatch.expectErrorAndClose();
            }
        }
    }

    @Test
    void deliversSavedCardChangesToCreatorAndMemberWhoJoinedByInvite() throws Exception {
        long ownerId = register("socket_owner");
        long memberId = register("socket_member");
        var board = createBoard(ownerId);
        long boardId = board.boardId();
        long otherBoardId = createBoard(memberId).boardId();
        var destination = topic(boardId);

        try (var owner = browser(); var member = browser()) {
            login(owner, "socket_owner");
            login(member, "socket_member");
            assertThat(get(member, "/boards/" + boardId).statusCode()).isEqualTo(403);
            expectSubscriptionDenied(member, destination);

            var joinPath = "/invites/" + board.inviteToken() + "/members";
            var createdMembership = change(member, "POST", joinPath, "application/json", "");
            var repeatedMembership = change(member, "POST", joinPath, "application/json", "");
            assertThat(createdMembership.statusCode()).isEqualTo(201);
            assertThat(createdMembership.headers().firstValue("Location")).contains("/api/v1/boards/" + boardId);
            assertThat(repeatedMembership.statusCode()).isEqualTo(200);
            assertThat(repeatedMembership.body()).isEqualTo(createdMembership.body());
            var joined = json.readValue(createdMembership.body(), JoinBoardResponse.class);
            var memberBoard = get(member, "/boards/" + boardId);
            assertThat(memberBoard.statusCode()).isEqualTo(200);
            assertThat(json.readTree(memberBoard.body()).at("/members/1/memberId").asLong())
                    .isEqualTo(joined.memberId());

            try (var first = connect(owner); var second = connect(member)) {
                first.subscribe("owner-board", destination);
                second.subscribe("member-board", destination);
                second.subscribe("other-board", topic(otherBoardId));
                awaitSubscriptions(destination, "owner-board", "member-board");
                awaitSubscriptions(topic(otherBoardId), "other-board");

                second.send("SEND\ndestination:/app/boards/" + boardId + "/cursor\ncontent-type:application/json\n\n"
                        + "{\"x\":-124,\"y\":75}\0");
                var cursor = receiveBoardEvent(first, boardId, "CURSOR_MOVED");
                assertThat(cursor.get("memberId").asLong()).isEqualTo(joined.memberId());
                assertThat(cursor.get("x").asInt()).isEqualTo(-124);
                assertThat(receiveBoardEvent(second, boardId, "CURSOR_MOVED")).isEqualTo(cursor);

                var created = changeCard(owner, "POST", "/boards/" + boardId + "/cards", """
                        {"category":"관광지"}
                        """, 201);
                var cardPath = "/cards/" + created.get("cardId").asLong();
                assertThat(created.get("version").asInt()).isZero();
                assertCardEvent(first, boardId, "CARD_CREATED", created);
                assertCardEvent(second, boardId, "CARD_CREATED", created);

                var edited = changeCard(member, "PATCH", cardPath, """
                        {"version":0,"nameDesc":"성산 산책","posX":40}
                        """, 200);
                assertThat(edited.get("nameDesc").asText()).isEqualTo("성산 산책");
                assertThat(edited.get("posX").asInt()).isEqualTo(40);
                assertThat(edited.get("version").asInt()).isEqualTo(1);
                assertCardEvent(first, boardId, "CARD_UPDATED", edited);
                assertCardEvent(second, boardId, "CARD_UPDATED", edited);

                var moved = changeCard(owner, "PATCH", cardPath, """
                        {"version":1,"posX":-120,"posY":75}
                        """, 200);
                assertThat(moved.get("posX").asInt()).isEqualTo(-120);
                assertThat(moved.get("posY").asInt()).isEqualTo(75);
                assertThat(moved.get("version").asInt()).isEqualTo(2);
                assertCardEvent(first, boardId, "CARD_MOVED", moved);
                assertCardEvent(second, boardId, "CARD_MOVED", moved);

                var detail = json.readTree(get(member, "/boards/" + boardId).body());
                assertThat(detail.get("cards").get(0)).isEqualTo(moved);
                var conflict = change(member, "PATCH", cardPath, "application/json", """
                        {"version":1,"posX":0}
                        """);
                assertThat(conflict.statusCode()).isEqualTo(409);

                var deleted = change(member, "DELETE", cardPath, "application/json", "");
                assertThat(deleted.statusCode()).isEqualTo(204);
                var deletion = receiveBoardEvent(first, boardId, "CARD_DELETED");
                assertThat(deletion.get("cardId").asLong()).isEqualTo(created.get("cardId").asLong());
                assertThat(receiveBoardEvent(second, boardId, "CARD_DELETED")).isEqualTo(deletion);
                assertThat(json.readTree(get(owner, "/boards/" + boardId).body()).get("cards").isEmpty()).isTrue();
                assertThat(change(owner, "DELETE", cardPath, "application/json", "").statusCode()).isEqualTo(404);
                second.expectNoMessage();
            }
        }
    }

    @Test
    void concurrentInviteRequestsReturnOneMembershipAndNotifyTheBoardOnce() throws Exception {
        long ownerId = register("socket_inviter");
        var board = createBoard(ownerId);
        var otherBoard = createBoard(ownerId);
        long userId = register("socket_invitee");
        var path = "/invites/" + board.inviteToken() + "/members";
        try (var owner = browser(); var first = browser(); var second = browser()) {
            login(owner, "socket_inviter");
            login(first, "socket_invitee");
            login(second, "socket_invitee");
            try (var socket = connect(owner)) {
                socket.subscribe("join-board", topic(board.boardId()));
                socket.subscribe("unrelated-board", topic(otherBoard.boardId()));
                awaitSubscriptions(topic(board.boardId()), "join-board");
                awaitSubscriptions(topic(otherBoard.boardId()), "unrelated-board");

                var firstRequest = changeRequest(first, "POST", path, "application/json", "");
                var secondRequest = changeRequest(second, "POST", path, "application/json", "");
                var firstJoin = first.sendAsync(firstRequest, HttpResponse.BodyHandlers.ofString());
                var secondJoin = second.sendAsync(secondRequest, HttpResponse.BodyHandlers.ofString());
                var firstResponse = firstJoin.get(5, TimeUnit.SECONDS);
                var secondResponse = secondJoin.get(5, TimeUnit.SECONDS);
                assertThat(List.of(firstResponse.statusCode(), secondResponse.statusCode()))
                        .containsExactlyInAnyOrder(200, 201);
                assertThat(firstResponse.body()).isEqualTo(secondResponse.body());
                var joined = json.readValue(firstResponse.body(), JoinBoardResponse.class);
                assertThat(joined.boardId()).isEqualTo(board.boardId());
                assertThat(joined.role()).isEqualTo("MEMBER");
                assertThat(jdbc.queryForList("""
                        SELECT member_id FROM member WHERE board_id = ? AND user_id = ?
                        """, Long.class, board.boardId(), userId)).containsExactly(joined.memberId());

                var event = receiveBoardEvent(socket, board.boardId(), "MEMBER_JOINED");
                var detail = json.readTree(get(first, "/boards/" + board.boardId()).body());
                assertThat(detail.get("myMemberId").asLong()).isEqualTo(joined.memberId());
                assertThat(event.get("member")).isEqualTo(detail.at("/members/1"));
                assertThat(event.get("member").get("nickname").asText()).isEqualTo("socket_invitee");
                socket.expectNoMessage();
            }
        }
    }

    @Test
    void skipsEventsWhenCardSaveOrDeletionRollsBack() throws Exception {
        long userId = register("socket_rollback");
        long boardId = createBoard(userId).boardId();
        var saved = boards.addCard(boardId, userId, CreateCardRequest.builder().category("관광지").build());
        try (var client = browser()) {
            login(client, "socket_rollback");
            try (var socket = connect(client)) {
                socket.subscribe("rollback-board", topic(boardId));
                awaitSubscriptions(topic(boardId), "rollback-board");

                transactions.executeWithoutResult(status -> {
                    boards.addCard(boardId, userId, CreateCardRequest.builder().category("기타").build());
                    boards.deleteCard(saved.cardId(), userId);
                    status.setRollbackOnly();
                });

                assertThat(boards.getDetail(boardId, userId).cards()).containsExactly(saved);
                socket.expectNoMessage();
            }
        }
    }

    @Test
    void sendsCommittedBoardDeletionToItsSubscribersAndDeniesNewSubscriptions() throws Exception {
        long ownerId = register("socket_deleted_board");
        register("socket_board_peer");
        var board = createBoard(ownerId);
        long boardId = board.boardId();
        long otherBoardId = createBoard(ownerId).boardId();
        var destination = topic(boardId);
        try (var owner = browser(); var member = browser()) {
            login(owner, "socket_deleted_board");
            login(member, "socket_board_peer");
            assertThat(change(member, "POST", "/invites/" + board.inviteToken() + "/members",
                    "application/json", "").statusCode()).isEqualTo(201);
            var path = "/boards/" + boardId;
            try (var first = connect(owner); var second = connect(member)) {
                first.subscribe("owner-board-delete", destination);
                second.subscribe("member-board-delete", destination);
                first.subscribe("unrelated-board-delete", topic(otherBoardId));
                awaitSubscriptions(destination, "owner-board-delete", "member-board-delete");
                awaitSubscriptions(topic(otherBoardId), "unrelated-board-delete");

                transactions.executeWithoutResult(status -> {
                    boards.deleteBoard(boardId, ownerId);
                    status.setRollbackOnly();
                });
                second.expectNoMessage();
                assertThat(get(member, path).statusCode()).isEqualTo(200);

                assertThat(change(owner, "DELETE", path, "application/json", "").statusCode()).isEqualTo(204);
                var deletion = receiveBoardEvent(first, boardId, "BOARD_DELETED");
                assertThat(receiveBoardEvent(second, boardId, "BOARD_DELETED")).isEqualTo(deletion);
                assertThat(get(member, path).statusCode()).isEqualTo(404);
                assertThat(change(owner, "DELETE", path, "application/json", "").statusCode()).isEqualTo(404);
                first.expectNoMessage();
                second.expectNoMessage();
            }
            expectSubscriptionDenied(member, destination);
        }
    }

    @Test
    void sendsBoardDeletionToMemberListsAndRejectsOtherAccountsTopic() throws Exception {
        long ownerId = register("socket_list_owner");
        long memberId = register("socket_list_member");
        long outsiderId = register("socket_list_other");
        var board = createBoard(ownerId);
        var memberList = "/topic/users/" + memberId + "/boards";
        var outsiderList = "/topic/users/" + outsiderId + "/boards";
        try (var owner = browser(); var member = browser(); var outsider = browser()) {
            login(owner, "socket_list_owner");
            login(member, "socket_list_member");
            login(outsider, "socket_list_other");
            assertThat(change(member, "POST", "/invites/" + board.inviteToken() + "/members",
                    "application/json", "").statusCode()).isEqualTo(201);
            expectSubscriptionDenied(outsider, memberList);

            try (var memberSocket = connect(member); var outsiderSocket = connect(outsider)) {
                memberSocket.subscribe("member-list", memberList);
                outsiderSocket.subscribe("outsider-list", outsiderList);
                awaitSubscriptions(memberList, "member-list");
                awaitSubscriptions(outsiderList, "outsider-list");
                String path = "/boards/" + board.boardId();

                transactions.executeWithoutResult(status -> {
                    boards.deleteBoard(board.boardId(), ownerId);
                    status.setRollbackOnly();
                });
                memberSocket.expectNoMessage();

                assertThat(change(owner, "DELETE", path, "application/json", "").statusCode()).isEqualTo(204);
                var event = receiveBoardEvent(memberSocket, memberList, board.boardId(), "BOARD_DELETED");
                assertThat(event.size()).isEqualTo(2);
                outsiderSocket.expectNoMessage();
            }
        }
    }

    @Test
    void deniesNonMembersAndDestinationsOutsideTheBoardSubscriptionContract() throws Exception {
        long ownerId = register("socket_restrict");
        register("socket_outsider");
        long boardId = createBoard(ownerId).boardId();
        try (var owner = browser(); var outsider = browser()) {
            login(owner, "socket_restrict");
            login(outsider, "socket_outsider");
            expectSubscriptionDenied(outsider, topic(boardId));
            expectSubscriptionDenied(owner, topic(Long.MAX_VALUE));
            expectSubscriptionDenied(owner, "/topic/boards/not-a-number");
            expectSubscriptionDenied(owner, "/topic/boards/9223372036854775808");
            expectSubscriptionDenied(owner, topic(boardId) + "/extra");
            expectSubscriptionDenied(owner, "/topic/unrelated");
        }
    }

    @Test
    void checksAccountStateAgainWhenSubscribingAndRejectsClientSend() throws Exception {
        long userId = register("socket_recheck");
        long boardId = createBoard(userId).boardId();
        try (var client = browser()) {
            login(client, "socket_recheck");
            try (var socket = connect(client)) {
                socket.send("SEND\ndestination:" + topic(boardId) + "\n\n검수 메시지\0");
                socket.expectErrorAndClose();
            }
            try (var socket = connect(client)) {
                // 소켓을 정리하기 직전에도 구독 요청에서 현재 계정 상태를 확인해야 한다.
                jdbc.update("""
                        UPDATE user_account SET deleted_at = CURRENT_TIMESTAMP, password_hash = NULL WHERE user_id = ?
                        """, userId);
                socket.subscribe("board", topic(boardId));
                socket.expectErrorAndClose();
            }
        }
    }

    private long register(String loginId) {
        auth.register(RegisterRequest.builder().loginId(loginId).password(PASSWORD).nickname(loginId).build());
        return jdbc.queryForObject("SELECT user_id FROM user_account WHERE login_id = ?", Long.class, loginId);
    }

    private CreateBoardResponse createBoard(long userId) {
        return boards.create(userId, CreateBoardRequest.builder()
                .title("제주 여행 보드")
                .startDate(LocalDate.of(2027, 1, 15)).endDate(LocalDate.of(2027, 1, 16))
                .dayStart(LocalTime.of(9, 0)).dayEnd(LocalTime.of(18, 0))
                .build());
    }

    private static String topic(long boardId) {
        return "/topic/boards/" + boardId;
    }

    private void awaitSubscriptions(String destination, String... ids) {
        var headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setDestination(destination);
        var probe = new GenericMessage<>(new byte[0], headers.getMessageHeaders());
        await().atMost(TIMEOUT).untilAsserted(() -> {
            var subscriptions = broker.getSubscriptionRegistry().findSubscriptions(probe);
            assertThat(subscriptions.values().stream().flatMap(List::stream)).containsExactlyInAnyOrder(ids);
        });
    }

    private void assertCardEvent(StompSocket socket, long boardId, String type, JsonNode card) throws Exception {
        assertThat(receiveBoardEvent(socket, boardId, type).get("card")).isEqualTo(card);
    }

    private JsonNode receiveBoardEvent(StompSocket socket, long boardId, String type) throws Exception {
        return receiveBoardEvent(socket, topic(boardId), boardId, type);
    }

    private JsonNode receiveBoardEvent(StompSocket socket, String destination, long boardId, String type)
            throws Exception {
        var frame = socket.receive();
        assertThat(frame).startsWith("MESSAGE\n").contains("\ndestination:" + destination + "\n");
        var event = json.readTree(frame.substring(frame.indexOf("\n\n") + 2, frame.lastIndexOf('\0')));
        assertThat(event.get("type").asText()).isEqualTo(type);
        assertThat(event.get("boardId").asLong()).isEqualTo(boardId);
        return event;
    }

    private void expectSubscriptionDenied(HttpClient client, String destination) throws Exception {
        try (var socket = connect(client)) {
            socket.subscribe("denied-board", destination);
            socket.expectErrorAndClose();
        }
    }

    private HttpClient browser() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(5)).build();
    }

    private URI api(String path) {
        return URI.create(origin() + "/api/v1" + path);
    }

    private String origin() {
        return "http://127.0.0.1:" + port;
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        var request = HttpRequest.newBuilder(api(path)).timeout(Duration.ofSeconds(5)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void login(HttpClient client, String loginId) throws Exception {
        assertThat(change(client, "POST", "/auth/login", "application/x-www-form-urlencoded",
                "loginId=" + loginId + "&password=" + PASSWORD).statusCode()).isEqualTo(204);
    }

    private JsonNode changeCard(HttpClient client, String method, String path, String body, int status)
            throws Exception {
        var response = change(client, method, path, "application/json", body);
        assertThat(response.statusCode()).isEqualTo(status);
        return json.readTree(response.body());
    }

    private HttpResponse<String> change(HttpClient client, String method, String path, String type, String body)
            throws Exception {
        return client.send(changeRequest(client, method, path, type, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest changeRequest(HttpClient client, String method, String path, String type, String body)
            throws Exception {
        var token = csrf(client);
        return HttpRequest.newBuilder(api(path)).timeout(Duration.ofSeconds(5))
                .header(token.headerName(), token.token()).header("Content-Type", type)
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private CsrfResponse csrf(HttpClient client) throws Exception {
        var response = get(client, "/auth/csrf");
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readValue(response.body(), CsrfResponse.class);
    }

    private StompSocket connect(HttpClient client) throws Exception {
        var token = csrf(client);
        var socket = open(client, origin());
        socket.send(connectFrame(token));
        assertThat(socket.receive()).startsWith("CONNECTED\n");
        return socket;
    }

    private static String connectFrame(CsrfResponse token) {
        String header = token == null ? "" : token.headerName() + ":" + token.token() + "\n";
        return "CONNECT\naccept-version:1.2\nhost:127.0.0.1\n" + header + "\n\0";
    }

    private StompSocket open(HttpClient client, String origin) throws Exception {
        var listener = new StompSocket();
        var uri = URI.create("ws://127.0.0.1:" + port + "/ws");
        listener.socket = client.newWebSocketBuilder().header("Origin", origin)
                .subprotocols("v12.stomp").buildAsync(uri, listener).get(5, TimeUnit.SECONDS);
        return listener;
    }

    private int upgradeStatus(HttpClient client, String origin) {
        var failure = assertThrows(ExecutionException.class, () -> open(client, origin));
        assertThat(failure.getCause()).isInstanceOf(WebSocketHandshakeException.class);
        return ((WebSocketHandshakeException) failure.getCause()).getResponse().statusCode();
    }

    private static final class StompSocket implements WebSocket.Listener, AutoCloseable {
        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder received = new StringBuilder();
        private WebSocket socket;

        @Override
        public CompletionStage<?> onText(WebSocket connection, CharSequence data, boolean last) {
            received.append(data);
            if (last) {
                frames.add(received.toString());
                received.setLength(0);
            }
            connection.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket connection, int statusCode, String reason) {
            closed.complete(statusCode);
            return null;
        }

        void subscribe(String id, String destination) throws Exception {
            send("SUBSCRIBE\nid:" + id + "\ndestination:" + destination + "\n\n\0");
        }

        void send(String frame) throws Exception {
            socket.sendText(frame, true).get(5, TimeUnit.SECONDS);
        }

        String receive() throws InterruptedException {
            String frame = frames.poll(5, TimeUnit.SECONDS);
            assertThat(frame).as("서버의 STOMP 프레임").isNotNull();
            return frame;
        }

        void expectErrorAndClose() throws Exception {
            assertThat(receive()).startsWith("ERROR\n");
            assertThat(closed.get(5, TimeUnit.SECONDS)).isEqualTo(1002);
        }

        void expectNoMessage() throws InterruptedException {
            assertThat(frames.poll(1, TimeUnit.SECONDS)).as("추가 STOMP 메시지").isNull();
        }

        @Override
        public void close() {
            socket.abort();
        }
    }
}
