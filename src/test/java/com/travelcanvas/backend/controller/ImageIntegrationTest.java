package com.travelcanvas.backend.controller;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import javax.imageio.ImageIO;

import com.travelcanvas.backend.model.dto.auth.CsrfResponse;
import com.travelcanvas.backend.model.dto.auth.RegisterRequest;
import com.travelcanvas.backend.model.dto.image.ImageResponse;
import com.travelcanvas.backend.model.service.AuthService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({"local", "test-db"})
class ImageIntegrationTest {
    private static final String UPLOAD = "/api/v1/boards/201/images";
    private static final String PASSWORD = "image-test-password";
    private static final int LIMIT = 5 * 1024 * 1024;
    @TempDir static Path directory;

    @Value("${local.server.port}") private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry properties) {
        properties.add("travel-canvas.images.directory", () -> directory.resolve("images").toString());
    }

    @BeforeAll
    static void prepare(@Autowired AuthService auth, @Autowired JdbcTemplate jdbc) {
        for (String login : List.of("img_owner", "img_member", "img_other", "img_leaver")) {
            auth.register(RegisterRequest.builder().loginId(login).password(PASSWORD).nickname(login).build());
        }
        jdbc.update("""
                INSERT INTO board (board_id, title, start_date, end_date, day_start, day_end, invite_token)
                VALUES (201, '제주', '2026-12-20', '2026-12-21', '09:00', '18:00', 'test-invite-1'),
                       (202, '다른 보드', '2026-12-20', '2026-12-21', '09:00', '18:00', 'test-invite-2')
                """);
        jdbc.update("""
                INSERT INTO member (board_id, user_id, alias, is_creator)
                SELECT CASE WHEN login_id = 'img_other' THEN 202 ELSE 201 END, user_id,
                       CONCAT('M', user_id), login_id = 'img_owner'
                FROM user_account WHERE login_id IN ('img_owner', 'img_member', 'img_other', 'img_leaver')
                """);
    }

    @Test
    void membersShareOriginalBytesWithServerDetectedMediaType() throws Exception {
        try (var owner = login("img_owner"); var member = login("img_member")) {
            for (String type : List.of("png", "jpeg", "webp")) {
                byte[] bytes = image(type);
                var result = upload(owner, UPLOAD, bytes, true);
                assertThat(result.statusCode()).isEqualTo(201);
                var saved = json.readValue(result.body(), ImageResponse.class);
                assertThat(saved.imageId()).doesNotContain("client", "/", "\\");
                assertThat(saved.imageUrl()).isEqualTo("/api/v1/images/" + saved.imageId());
                assertThat(result.headers().firstValue("Location")).contains(saved.imageUrl());
                assertThat(Files.readAllBytes(directory.resolve("images").resolve(saved.imageId()))).isEqualTo(bytes);
                var response = get(member, saved.imageUrl());
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(response.headers().firstValue("Content-Type")).contains("image/" + type);
                assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
                assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
                assertThat(response.body()).isEqualTo(bytes);
            }
        }
    }

    @Test
    void checksMembershipForEachUploadAndRead() throws Exception {
        try (var owner = login("img_owner"); var outsider = login("img_other");
             var leaver = login("img_leaver"); var guest = browser()) {
            byte[] png = image("png");
            var saved = json.readValue(upload(owner, UPLOAD, png, true).body(), ImageResponse.class);
            assertError(upload(guest, UPLOAD, png, true), 401, "ERR_UNAUTHENTICATED");
            assertError(get(guest, saved.imageUrl()), 401, "ERR_UNAUTHENTICATED");
            assertError(upload(owner, UPLOAD, png, false), 403, "ERR_CSRF_INVALID");
            assertError(upload(outsider, UPLOAD, png, true), 403, "ERR_BOARD_FORBIDDEN");
            assertError(get(outsider, saved.imageUrl()), 403, "ERR_BOARD_FORBIDDEN");
            assertError(get(outsider, saved.imageUrl().replace("/201-", "/202-")), 404, "ERR_NOT_FOUND");
            assertError(get(owner, "/api/v1/images/invalid.png"), 404, "ERR_NOT_FOUND");
            assertError(upload(owner, "/api/v1/boards/999/images", png, true), 404, "ERR_NOT_FOUND");
            assertThat(get(leaver, saved.imageUrl()).statusCode()).isEqualTo(200);
            jdbc.update("DELETE FROM member WHERE user_id = (SELECT user_id FROM user_account WHERE login_id = ?)",
                    "img_leaver");
            assertError(get(leaver, saved.imageUrl()), 403, "ERR_BOARD_FORBIDDEN");
        }
    }

    @Test
    void enforcesSizeAndRejectsInvalidBytesWithoutSavingFiles() throws Exception {
        try (var member = login("img_member")) {
            byte[] png = image("png");
            var exact = upload(member, UPLOAD, Arrays.copyOf(png, LIMIT), true);
            assertThat(exact.statusCode()).isEqualTo(201);
            var before = storedFiles();
            for (byte[] invalid : List.of(new byte[0], "not a png".getBytes(StandardCharsets.UTF_8),
                    Arrays.copyOf(png, 16), image("gif"), Arrays.copyOf(png, LIMIT + 1))) {
                assertError(upload(member, UPLOAD, invalid, true), 400, "ERR_IMAGE_INVALID");
            }
            assertThat(storedFiles()).containsExactlyInAnyOrderElementsOf(before);
        }
    }

    @Test
    void returnsImageErrorWithoutDroppingTheConnectionForOversizedRequests() throws Exception {
        try (var member = login("img_member")) {
            var before = storedFiles();
            byte[] png = image("png");
            for (int sizeMb : List.of(6, 9)) {
                var response = upload(member, UPLOAD, Arrays.copyOf(png, sizeMb * 1024 * 1024), true);
                assertError(response, 400, "ERR_IMAGE_INVALID");
                assertThat(json.readTree(response.body()).path("field").asString()).isEqualTo("file");
            }
            // 두 파일 모두 5MB 이하지만 multipart 경계를 합치면 전체 요청 제한인 6MB를 넘는다.
            var pair = uploadParts(member, UPLOAD, Arrays.copyOf(png, 3 * 1024 * 1024), true, List.of("file", "file"));
            assertError(pair, 400, "ERR_IMAGE_INVALID");
            assertThat(json.readTree(pair.body()).path("field").asString()).isEqualTo("file");
            assertThat(storedFiles()).containsExactlyInAnyOrderElementsOf(before);
        }
    }

    @Test
    void requiresExactlyOneFileAndDoesNotSavePartOfAMultipleUpload() throws Exception {
        try (var member = login("img_member")) {
            var before = storedFiles();
            byte[] png = image("png");
            for (var names : List.of(List.of("other"), List.of("file", "file"), List.of("file", "other"))) {
                var response = uploadParts(member, UPLOAD, png, true, names);
                assertError(response, 400, "ERR_IMAGE_INVALID");
                assertThat(json.readTree(response.body()).path("field").asString()).isEqualTo("file");
            }
            assertThat(storedFiles()).containsExactlyInAnyOrderElementsOf(before);
        }
    }

    private List<Path> storedFiles() throws Exception {
        try (var paths = Files.list(Files.createDirectories(directory.resolve("images")))) {
            return paths.toList();
        }
    }

    private static byte[] image(String format) throws Exception {
        if ("webp".equals(format)) {
            // 단색 1×1 무손실 WebP
            return Base64.getDecoder().decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==");
        }
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), format, output);
        return output.toByteArray();
    }

    private HttpClient browser() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    }

    private HttpClient login(String loginId) throws Exception {
        var client = browser();
        var token = csrf(client);
        var request = request("/api/v1/auth/login").header(token.headerName(), token.token())
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("loginId=" + loginId + "&password=" + PASSWORD)).build();
        assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(204);
        return client;
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
    }

    private HttpResponse<byte[]> get(HttpClient client, String path) throws Exception {
        return client.send(request(path).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private CsrfResponse csrf(HttpClient client) throws Exception {
        return json.readValue(get(client, "/api/v1/auth/csrf").body(), CsrfResponse.class);
    }

    private HttpResponse<byte[]> upload(HttpClient client, String path, byte[] bytes, boolean withCsrf)
            throws Exception {
        return uploadParts(client, path, bytes, withCsrf, List.of("file"));
    }

    private HttpResponse<byte[]> uploadParts(HttpClient client, String path, byte[] bytes, boolean withCsrf,
                                             List<String> names) throws Exception {
        var builder = request(path).header("Content-Type", "multipart/form-data; boundary=test-boundary");
        if (withCsrf) {
            var token = csrf(client);
            builder.header(token.headerName(), token.token());
        }
        // 모든 요청에 같은 파일명과 형식을 붙여 서버가 실제 바이트로 판단하는지 확인한다.
        var parts = new ArrayList<HttpRequest.BodyPublisher>();
        for (String name : names) {
            parts.add(HttpRequest.BodyPublishers.ofString("--test-boundary\r\nContent-Disposition: form-data; name=\""
                    + name + "\"; filename=\"../client.png\"\r\nContent-Type: image/png\r\n\r\n"));
            parts.add(HttpRequest.BodyPublishers.ofByteArray(bytes));
            parts.add(HttpRequest.BodyPublishers.ofString("\r\n"));
        }
        parts.add(HttpRequest.BodyPublishers.ofString("--test-boundary--\r\n"));
        var body = HttpRequest.BodyPublishers.concat(parts.toArray(HttpRequest.BodyPublisher[]::new));
        return client.send(builder.POST(body).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private void assertError(HttpResponse<byte[]> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(json.readTree(response.body()).path("code").asString()).isEqualTo(code);
    }
}
