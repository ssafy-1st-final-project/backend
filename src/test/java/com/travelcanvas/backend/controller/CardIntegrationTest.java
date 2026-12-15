package com.travelcanvas.backend.controller;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.List;

import javax.imageio.ImageIO;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.dto.board.BoardDetailResponse;
import com.travelcanvas.backend.model.dto.card.CreateCardRequest;
import com.travelcanvas.backend.model.dto.image.ImageResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test-db"})
@Transactional
class CardIntegrationTest {
    private static final String CARDS = "/api/v1/boards/{boardId}/cards";
    private static final String DETAIL = "/api/v1/boards/{boardId}";
    private static final String CATEGORY_ONLY = """
            {"category":"관광지"}
            """;

    @TempDir static Path imageDirectory;

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;

    @DynamicPropertySource
    static void imageStorage(DynamicPropertyRegistry properties) {
        properties.add("travel-canvas.images.directory", () -> imageDirectory.toString());
    }

    @BeforeEach
    void prepare() {
        jdbc.update("""
                INSERT INTO user_account (user_id, provider, provider_user_id, nickname, onboarded)
                VALUES (701, 'KAKAO', 'card-701', '보드 생성자', TRUE),
                       (702, 'KAKAO', 'card-702', '동행', TRUE),
                       (703, 'KAKAO', 'card-703', '다른 보드 생성자', TRUE),
                       (704, 'KAKAO', 'card-704', '가입 전', FALSE)
                """);
        jdbc.update("""
                INSERT INTO board (board_id, title, start_date, end_date, day_start, day_end, invite_token, updated_at)
                VALUES (711, '제주', '2027-01-15', '2027-01-17', '09:00', '18:00', 'card-board-711',
                        '2000-01-01 00:00:00'),
                       (712, '다른 보드', '2027-01-15', '2027-01-17', '09:00', '18:00', 'card-board-712',
                        '2000-01-01 00:00:00')
                """);
        jdbc.update("""
                INSERT INTO member (member_id, board_id, user_id, alias, is_creator)
                VALUES (721, 711, 701, 'M1', TRUE), (722, 711, 702, 'M2', FALSE), (723, 712, 703, 'M1', TRUE)
                """);
        jdbc.update("""
                INSERT INTO place (place_id, external_id, name, lat, lng, deactivated_at)
                VALUES (731, 'card-place-731', '제주 관광지', 33.5, 126.5, NULL),
                       (732, 'card-place-732', '이전 관광지', 33.5, 126.5, CURRENT_TIMESTAMP)
                """);
    }

    @Test
    void createsCategoryOnlyCardAndReadsItThroughBoardDetail() throws Exception {
        var response = create(711, session(702), CATEGORY_ONLY)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.authorMemberId").value(722))
                .andExpect(jsonPath("$.category").value("관광지"))
                .andExpect(jsonPath("$.posX").value(0))
                .andExpect(jsonPath("$.posY").value(0))
                .andExpect(jsonPath("$.version").value(0))
                .andReturn().getResponse();
        var created = json.readValue(response.getContentAsByteArray(), BoardDetailResponse.Card.class);
        assertThat(created.cardId()).isPositive();
        assertThat(created.nameDesc()).isNull();
        assertThat(created.placeId()).isNull();
        assertThat(created.imageUrl()).isNull();

        var detail = mvc.perform(get(DETAIL, 711).session(session(701)))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        assertThat(json.readValue(detail.getContentAsByteArray(), BoardDetailResponse.class).cards())
                .containsExactly(created);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM board WHERE board_id = 711 AND updated_at > '2000-01-01 00:00:00'
                """, Long.class)).isOne();
    }

    @Test
    void storesOptionalFieldsAndRejectsAnImageFromAnotherBoard() throws Exception {
        var creator = session(701);
        String foreignImageId = upload(712, session(703));
        var foreignImage = CreateCardRequest.builder().category("숙소").imageId(foreignImageId).build();
        expectInvalid(creator, json.writeValueAsString(foreignImage), "ERR_INVALID_CARD", "imageId");
        var request = CreateCardRequest.builder()
                .category("숙소")
                .nameDesc("제주 여행 중 들를 곳")
                .imageId(upload(711, creator))
                .placeId(731L)
                .posX(-40)
                .posY(75)
                .build();
        create(711, creator, json.writeValueAsString(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.placeId").value(731))
                .andExpect(jsonPath("$.imageUrl").value("/api/v1/images/" + request.imageId()));
        mvc.perform(get(DETAIL, 711).session(creator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(1))
                .andExpect(jsonPath("$.cards[0].category").value("숙소"))
                .andExpect(jsonPath("$.cards[0].nameDesc").value(request.nameDesc()))
                .andExpect(jsonPath("$.cards[0].posX").value(-40))
                .andExpect(jsonPath("$.cards[0].posY").value(75));
    }

    @Test
    void rejectsInvalidRequestsWithoutCreatingAnyCards() throws Exception {
        var creator = session(701);
        expectInvalid(creator, "{}", "ERR_CATEGORY_REQUIRED", "category");
        expectInvalid(creator, "{\"category\":\"산책\"}", "ERR_CATEGORY_REQUIRED", "category");
        expectInvalid(creator, json.writeValueAsString(
                CreateCardRequest.builder().category("기타").nameDesc("가".repeat(501)).build()),
                "ERR_INVALID_CARD", "nameDesc");
        expectInvalid(creator, "{\"category\":\"관광지\",\"placeId\":732}", "ERR_INVALID_CARD", "placeId");
        expectInvalid(creator, "{\"category\":\"관광지\",\"imageId\":\"missing\"}", "ERR_INVALID_CARD", "imageId");
        create(711, creator, "{")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_INVALID_CARD"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM card WHERE board_id = 711", Long.class)).isZero();
    }

    @Test
    void checksAuthenticationOnboardingMembershipAndCsrf() throws Exception {
        create(711, new MockHttpSession(), CATEGORY_ONLY).andExpect(status().isUnauthorized());
        create(711, session(704), CATEGORY_ONLY).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_ONBOARDING_REQUIRED"));
        create(711, session(703), CATEGORY_ONLY).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_BOARD_FORBIDDEN"));
        create(Long.MAX_VALUE, session(701), CATEGORY_ONLY).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_NOT_FOUND"));
        mvc.perform(post(CARDS, 711).session(session(701))
                        .contentType(MediaType.APPLICATION_JSON).content(CATEGORY_ONLY))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_CSRF_INVALID"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM card WHERE board_id = 711", Long.class)).isZero();
    }

    private void expectInvalid(MockHttpSession session, String body, String code, String field) throws Exception {
        create(711, session, body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(code)).andExpect(jsonPath("$.field").value(field));
    }

    private ResultActions create(long boardId, MockHttpSession session, String body) throws Exception {
        var csrf = csrf(session);
        return mvc.perform(post(CARDS, boardId).session(session).header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String upload(long boardId, MockHttpSession session) throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", bytes);
        var file = new MockMultipartFile("file", "synthetic.png", "image/png", bytes.toByteArray());
        var csrf = csrf(session);
        var response = mvc.perform(multipart("/api/v1/boards/{boardId}/images", boardId).file(file)
                        .session(session).header(csrf.headerName(), csrf.token()))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return json.readValue(response.getContentAsByteArray(), ImageResponse.class).imageId();
    }

    private CsrfResponse csrf(MockHttpSession session) throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf").session(session))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readValue(response.getContentAsByteArray(), CsrfResponse.class);
    }

    private static MockHttpSession session(long userId) {
        var session = new MockHttpSession();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(userId, "카드 검수 계정"), null, List.of());
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(authentication));
        return session;
    }
}
