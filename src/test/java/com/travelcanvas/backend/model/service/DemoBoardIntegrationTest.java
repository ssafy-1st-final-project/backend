package com.travelcanvas.backend.model.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dao.DemoBoardMapper;
import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.dto.auth.RegisterRequest;
import com.travelcanvas.backend.model.service.benchmark.DevDataset;
import com.travelcanvas.backend.model.service.board.BoardService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:demo_board;MODE=MySQL",
        "travel-canvas.demo.enabled=true", "DEMO_LOGIN_ID=Example_Dev"})
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test-db"})
class DemoBoardIntegrationTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
    @TempDir static Path photoDirectory;
    @Autowired private MockMvc mvc;
    @Autowired private JsonMapper json;
    @Autowired private AuthService auth;
    @Autowired private BoardService boards;
    @Autowired private ImageService images;
    @Autowired private DemoBoardMapper mapper;
    @Autowired private DevDataset dataset;
    @Autowired private TransactionOperations transactions;
    @Autowired private BCryptPasswordEncoder encoder;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void credentials(DynamicPropertyRegistry properties) {
        properties.add("DEMO_PASSWORD", () -> PASSWORD);
        properties.add("travel-canvas.images.directory", photoDirectory::toString);
    }

    private MockHttpSession login(String loginId) throws Exception {
        var session = new MockHttpSession();
        var result = mvc.perform(get("/api/v1/auth/csrf").session(session)).andReturn();
        var csrf = json.readValue(result.getResponse().getContentAsByteArray(), CsrfResponse.class);
        mvc.perform(post("/api/v1/auth/login").session(session).header(csrf.headerName(), csrf.token())
                .formField("loginId", loginId).formField("password", PASSWORD)).andExpect(status().isNoContent());
        return session;
    }

    @Test
    void startupCreatesALoginWithBenchmarkAccessAndAnEditableDev01Board() throws Exception {
        var session = login("example_dev");
        mvc.perform(get("/api/v1/me").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.developer").value(true));
        mvc.perform(get("/api/v1/benchmarks/catalog").session(session)).andExpect(status().isOk());

        long userId = auth.loginWithPassword("example_dev", PASSWORD).orElseThrow().userId();
        var list = boards.findMyBoards(userId).items();
        assertThat(list).singleElement().satisfies(item -> assertThat(item.role()).isEqualTo("CREATOR"));
        var board = boards.getDetail(list.getFirst().boardId(), userId);
        var scenario = dataset.scenario("dev01");
        assertThat(board.title()).isEqualTo(scenario.title());
        assertThat(board.startDate()).isEqualTo("2027-04-05");
        assertThat(board.endDate()).isEqualTo("2027-04-06");
        assertThat(board.lodgingPlaceId()).isEqualTo(mapper.findPlaceId("2876795"));
        assertThat(board.cards()).hasSize(12).zipSatisfy(scenario.cards(), (card, input) -> {
            assertThat(card.nameDesc()).isEqualTo(input.nameDesc());
            assertThat(card.category()).isEqualTo(input.category());
            assertThat(card.placeName()).isEqualTo(input.placeName());
            if (input.placeId() != null) {
                assertThat(card.openingHours().unverified()).isFalse();
            }
        });
        assertThat(board.cards().stream().filter(card -> card.posY() == 16)).hasSize(5);
        assertThat(jdbc.queryForObject("SELECT data_origin FROM board WHERE board_id = ?", String.class,
                board.boardId())).isEqualTo("REAL_USER");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log", Integer.class)).isZero();
    }

    @Test
    @Transactional
    void onlyBoardMembersCanReadTheTwelveBundledPhotosThroughTheImageApi() throws Exception {
        var owner = login("example_dev");
        auth.register(RegisterRequest.builder().loginId("outside").nickname("다른 회원").password(PASSWORD).build());
        var outside = login("outside");
        long userId = auth.loginWithPassword("example_dev", PASSWORD).orElseThrow().userId();
        long boardId = boards.findMyBoards(userId).items().getFirst().boardId();
        var cards = boards.getDetail(boardId, userId).cards();
        var originals = dataset.scenario("dev01").cards();
        assertThat(cards).hasSize(12).extracting(card -> card.imageUrl()).doesNotHaveDuplicates();
        for (int index = 0; index < cards.size(); index++) {
            String url = cards.get(index).imageUrl();
            var photo = new ClassPathResource("demo/dev01/" + originals.get(index).cardId() + ".jpg");
            assertThat(url).startsWith("/api/v1/images/" + boardId + "-").endsWith(".jpg");
            mvc.perform(get(url).session(owner)).andExpect(status().isOk())
                    .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                    .andExpect(content().bytes(photo.getContentAsByteArray()));
        }
        String url = cards.getFirst().imageUrl();
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(url).session(outside)).andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    void restartPreservesChangesAndDoesNotRestoreRevokedAccessOrWithdrawnAccounts() throws IOException {
        long userId = auth.loginWithPassword("example_dev", PASSWORD).orElseThrow().userId();
        var boardId = boards.findMyBoards(userId).items().getFirst().boardId();
        boards.deleteCard(boards.getDetail(boardId, userId).cards().getFirst().cardId(), userId);
        jdbc.update("UPDATE user_account SET developer = FALSE WHERE user_id = ?", userId);
        var existingPhotos = storedPhotos();
        start("EXAMPLE_DEV", UUID.randomUUID().toString());
        assertThat(storedPhotos()).isEqualTo(existingPhotos);
        assertThat(auth.loginWithPassword("example_dev", PASSWORD)).isPresent();
        assertThat(auth.getProfile(userId).developer()).isFalse();
        assertThat(boards.findMyBoards(userId).items()).hasSize(1);
        assertThat(boards.getDetail(boardId, userId).cards()).hasSize(11);
        auth.withdraw(userId, PASSWORD);
        start("example_dev", PASSWORD);
        assertThat(auth.loginWithPassword("example_dev", PASSWORD)).isEmpty();
    }

    @Test
    @Transactional
    void neverGrantsPrivilegesToAnExistingMemberOrCreatesAnAccountWithABadSecret() {
        auth.register(RegisterRequest.builder().loginId("taken").nickname("기존 회원").password(PASSWORD).build());
        start("Taken", PASSWORD);
        long userId = auth.loginWithPassword("taken", PASSWORD).orElseThrow().userId();
        assertThat(auth.getProfile(userId).developer()).isFalse();
        assertThat(boards.findMyBoards(userId).items()).isEmpty();
        start("missing", "");
        start("blank", " ".repeat(16));
        assertThat(mapper.loginIdExists("missing")).isFalse();
        assertThat(mapper.loginIdExists("blank")).isFalse();
    }

    @Test
    void inactivePlaceRollsBackTheEntireSeedAndAllowsALaterRetry() throws IOException {
        int count = jdbc.queryForObject("SELECT COUNT(*) FROM board", Integer.class);
        var existingPhotos = storedPhotos();
        jdbc.update("UPDATE place SET deactivated_at = CURRENT_TIMESTAMP WHERE external_id = '126460'");
        try {
            start("retry_demo", PASSWORD);
            assertThat(mapper.loginIdExists("retry_demo")).isFalse();
            assertThat(storedPhotos()).isEqualTo(existingPhotos);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM board", Integer.class)).isEqualTo(count);
        } finally {
            jdbc.update("UPDATE place SET deactivated_at = NULL WHERE external_id = '126460'");
        }
        start("retry_demo", PASSWORD);
        assertThat(mapper.loginIdExists("retry_demo")).isTrue();
        assertThat(storedPhotos()).hasSize(existingPhotos.size() + 12);
    }

    @Test
    void concurrentInstancesCreateOneBoardAndReuseExistingPlaces() throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                start("parallel_demo", PASSWORD);
                return null;
            });
            barrier.await(5, TimeUnit.SECONDS);
            start("parallel_demo", PASSWORD);
            first.get(10, TimeUnit.SECONDS);
        }
        long userId = auth.loginWithPassword("parallel_demo", PASSWORD).orElseThrow().userId();
        assertThat(boards.findMyBoards(userId).items()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM place WHERE source = 'TOURAPI'", Integer.class))
                .isEqualTo(5);
    }

    private Set<Path> storedPhotos() throws IOException {
        try (var files = Files.list(photoDirectory)) {
            return files.collect(Collectors.toSet());
        }
    }

    private void start(String loginId, String password) {
        var env = new MockEnvironment().withProperty("DEMO_LOGIN_ID", loginId).withProperty("DEMO_PASSWORD", password);
        new DemoBoardInitializer(env, transactions, encoder, mapper, dataset, boards, images, json).run(null);
    }
}
