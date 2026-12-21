package com.travelcanvas.backend.config;

import com.travelcanvas.backend.exception.ApiError;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;

@Configuration(proxyBeanMethods = false)
@Profile(SwaggerConfig.PROFILE)
class SwaggerConfig {

    static final String PROFILE = "local & swagger";
    private static final String CSRF_SCHEME = "csrfToken";

    @Bean
    OpenAPI travelCanvasApi() {
        var components = new Components().addSecuritySchemes(CSRF_SCHEME, new SecurityScheme()
                .type(SecurityScheme.Type.APIKEY)
                .in(SecurityScheme.In.HEADER)
                .name("X-CSRF-TOKEN"));
        return new OpenAPI().components(components).info(new Info()
                .title("AI 여행 캔버스 API")
                .version("v1")
                .description("""
                        1. `GET /api/v1/auth/csrf`를 실행하고 응답의 `token`을 복사합니다.
                        2. 위쪽 **Authorize**에서 `csrfToken` 값을 넣고 가입, 로그인 또는 로그아웃을 실행합니다.
                        3. 로그인·로그아웃 뒤에는 토큰을 다시 발급받아 **Authorize**의 값을 교체합니다.
                        """));
    }

    @Bean
    OpenApiCustomizer authFilterEndpoints(Environment environment) {
        return api -> {
            ModelConverters.getInstance(true).readAll(ApiError.class).forEach(api.getComponents()::addSchemas);
            // MVC 컨트롤러에 없는 로그인·로그아웃 필터 경로를 OpenAPI에 등록한다.
            api.path("/api/v1/auth/login", new PathItem().post(localLogin()));
            api.path("/api/v1/logout", new PathItem().post(csrfProtectedPost("로그아웃", "현재 세션을 종료했습니다.")));
            api.path("/ws", new PathItem().get(boardSocket()));
            if (environment.matchesProfiles(KakaoLoginConfig.PROFILE)) {
                api.path("/oauth2/authorization/kakao", new PathItem().get(
                        kakaoRedirect("카카오 로그인 시작", "카카오 인증 화면으로 이동합니다.")));
                api.path("/login/oauth2/code/kakao", new PathItem().get(
                        kakaoRedirect("카카오 로그인 콜백", "성공 시 /login, 실패 시 /login?error=oauth로 이동합니다.")
                                .description("카카오 인증 서버가 브라우저를 이 경로로 돌려보냅니다.")
                                .addParametersItem(kakaoCallbackParameter("state", "인증 요청을 확인하는 값").required(true))
                                .addParametersItem(kakaoCallbackParameter("code", "인증 성공 시 전달하는 인증 코드"))
                                .addParametersItem(kakaoCallbackParameter("error", "인증 실패 시 전달하는 오류 코드"))));
            }

            var registration = api.getPaths().get("/api/v1/auth/register").getPost();
            registration.addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME));
            registration.getResponses().addApiResponse("400", apiError("가입 입력을 확인해 주세요."))
                    .addApiResponse("403", apiError("CSRF 토큰이 없거나 유효하지 않습니다."))
                    .addApiResponse("409", apiError("이미 사용 중인 아이디입니다."));

            var profile = api.getPaths().get("/api/v1/me");
            profile.getGet().getResponses().addApiResponse("401", apiError("로그인이 필요합니다."));
            profileChange(profile.getPatch(), "닉네임을 확인해 주세요. (ERR_INVALID_NICKNAME)");
            profileChange(profile.getDelete(), "현재 비밀번호를 확인해 주세요. (ERR_INVALID_CURRENT_PASSWORD)");

            var createBoard = api.getPaths().get("/api/v1/boards").getPost();
            createBoard.addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME));
            createBoard.getResponses()
                    .addApiResponse("400", apiError("보드 이름, 날짜, 활동 시간 또는 숙소를 확인해 주세요. (ERR_INVALID_TRIP)"))
                    .addApiResponse("401", apiError("로그인이 필요합니다."))
                    .addApiResponse("403", apiError("온보딩과 CSRF 토큰을 확인해 주세요."));

            api.getPaths().get("/api/v1/invites/{inviteToken}").getGet().getResponses()
                    .addApiResponse("404", apiError("유효한 초대 링크가 필요합니다. (ERR_INVITE_NOT_FOUND)"));
            var joinBoard = api.getPaths().get("/api/v1/invites/{inviteToken}/members").getPost();
            joinBoard.addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME));
            joinBoard.getResponses()
                    .addApiResponse("401", apiError("로그인이 필요합니다."))
                    .addApiResponse("403", apiError("온보딩과 CSRF 토큰을 확인해 주세요."))
                    .addApiResponse("404", apiError("유효한 초대 링크가 필요합니다. (ERR_INVITE_NOT_FOUND)"));

            api.getPaths().get("/api/v1/me/boards").getGet().getResponses()
                    .addApiResponse("401", apiError("로그인이 필요합니다."))
                    .addApiResponse("403", apiError("온보딩을 완료해 주세요."));
            var boardDetail = api.getPaths().get("/api/v1/boards/{boardId}");
            boardDetail.getGet().getResponses()
                    .addApiResponse("401", apiError("로그인이 필요합니다."))
                    .addApiResponse("403", apiError("온보딩과 보드 참여 여부를 확인해 주세요."))
                    .addApiResponse("404", apiError("보드를 찾을 수 없습니다."));
            var deleteBoard = boardDetail.getDelete();
            deleteBoard.addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME));
            deleteBoard.getResponses()
                    .addApiResponse("401", apiError("로그인이 필요합니다."))
                    .addApiResponse("403", apiError("보드 생성자 권한, 온보딩과 CSRF 토큰을 확인해 주세요."))
                    .addApiResponse("404", apiError("보드가 없거나 이미 삭제되었습니다. (ERR_NOT_FOUND)"));

            api.getPaths().get("/api/v1/places").getGet().getResponses()
                    .addApiResponse("401", apiError("로그인이 필요합니다."))
                    .addApiResponse("403", apiError("온보딩을 완료해 주세요."));

            var createCard = api.getPaths().get("/api/v1/boards/{boardId}/cards").getPost();
            createCard.addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME));
            createCard.getResponses()
                    .addApiResponse("400", apiError("카테고리 누락·오류(ERR_CATEGORY_REQUIRED) 또는 입력 오류(ERR_INVALID_CARD)"))
                    .addApiResponse("401", apiError("로그인이 필요합니다."))
                    .addApiResponse("403", apiError("온보딩, 보드 참여 여부와 CSRF 토큰을 확인해 주세요."))
                    .addApiResponse("404", apiError("보드를 찾을 수 없습니다."));

            var upload = api.getPaths().get("/api/v1/boards/{boardId}/images").getPost();
            upload.getRequestBody().setRequired(true);
            upload.addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME));
            upload.getResponses().addApiResponse("400",
                    apiError("파일 누락, 빈 파일, 여러 파일 또는 형식·크기 오류 (ERR_IMAGE_INVALID)"));
            imageErrors(upload);
            imageErrors(api.getPaths().get("/api/v1/images/{imageId}").getGet());

            var arrange = api.getPaths().get("/api/v1/boards/{boardId}/arrangements").getPost();
            traceHeaders(arrange, "201");
            traceHeaders(api.getPaths().get("/api/v1/candidate-sets/{candidateSetId}/constraints").getPost(),
                    "201", "409");
            traceHeaders(api.getPaths().get("/api/v1/candidate-sets/{candidateSetId}/itineraries").getPost(),
                    "201", "409", "422", "503");
            arrange.addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME));
            arrange.getResponses()
                    .addApiResponse("400", apiError("정리 기준 오류(ERR_INVALID_AXIS) 또는 빈 보드(ERR_NO_CARDS)"))
                    .addApiResponse("401", apiError("로그인이 필요합니다."))
                    .addApiResponse("403", apiError("온보딩, 보드 참여 여부와 CSRF 토큰을 확인해 주세요."))
                    .addApiResponse("404", apiError("보드를 찾을 수 없습니다."));

            var applyArrangement = api.getPaths().get("/api/v1/arrangements/{arrangementId}/apply").getPost();
            applyArrangement.addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME));
            applyArrangement.getResponses()
                    .addApiResponse("401", apiError("로그인이 필요합니다."))
                    .addApiResponse("403", apiError("미리보기 요청자와 현재 보드 참여 여부, CSRF 토큰을 확인해 주세요."))
                    .addApiResponse("404", apiError("정리 미리보기를 찾을 수 없습니다."))
                    .addApiResponse("409", apiError("이미 처리한 미리보기입니다. (ERR_ARRANGEMENT_STALE)"));

            var onboarding = api.getPaths().get("/api/v1/me/onboarding").getPost();
            onboarding.addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME));
            onboarding.getResponses().addApiResponse("400", apiError("닉네임을 확인해 주세요."))
                    .addApiResponse("401", apiError("로그인이 필요합니다."))
                    .addApiResponse("403", apiError("카카오 계정과 CSRF 토큰을 확인해 주세요."));
        };
    }

    private void traceHeaders(Operation operation, String... statuses) {
        for (String status : statuses) {
            operation.getResponses().get(status).addHeaderObject("X-Trace-Id", new Header()
                    .description("AI 추적을 시작한 요청의 서버 발급 ID. 조건 해석과 후속 일정 계산에서 공유합니다.")
                    .schema(new StringSchema().pattern("^[0-9a-f]{32}$")));
        }
    }

    private void imageErrors(Operation operation) {
        operation.getResponses().addApiResponse("401", apiError("로그인이 필요합니다."))
                .addApiResponse("403", apiError("온보딩, 보드 참여 여부와 업로드 시 CSRF 토큰을 확인해 주세요."))
                .addApiResponse("404", apiError("보드 또는 이미지를 찾을 수 없습니다."))
                .addApiResponse("500", apiError("서버가 이미지를 저장하거나 읽지 못했습니다."));
    }

    private void profileChange(Operation operation, String invalidInput) {
        operation.addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME));
        operation.getResponses().addApiResponse("400", apiError(invalidInput))
                .addApiResponse("401", apiError("로그인이 필요합니다."))
                .addApiResponse("403", apiError("닉네임 확인 상태와 CSRF 토큰을 확인해 주세요."));
    }

    private Operation localLogin() {
        var credentials = new ObjectSchema()
                .addProperty("loginId", new StringSchema())
                .addProperty("password", new StringSchema().format("password"))
                .addRequiredItem("loginId")
                .addRequiredItem("password");
        var form = new Content().addMediaType(MediaType.APPLICATION_FORM_URLENCODED_VALUE,
                new io.swagger.v3.oas.models.media.MediaType().schema(credentials));
        var operation = csrfProtectedPost("일반 로그인", "로그인 세션을 만들었습니다.")
                .requestBody(new RequestBody().required(true).content(form));
        operation.getResponses().addApiResponse("401", apiError("아이디 또는 비밀번호를 확인해 주세요."));
        return operation;
    }

    private Operation csrfProtectedPost(String summary, String success) {
        return new Operation().summary(summary).addTagsItem("인증")
                .addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME))
                .responses(new ApiResponses().addApiResponse("204", new ApiResponse().description(success))
                        .addApiResponse("403", apiError("CSRF 토큰이 없거나 유효하지 않습니다.")));
    }

    private Operation boardSocket() {
        return new Operation().summary("보드 WebSocket 연결").addTagsItem("보드")
                .description("""
                        동일 출처에서 로그인 세션으로 WebSocket 연결을 엽니다.
                        CSRF 토큰을 STOMP CONNECT 헤더에 넣고 /topic/boards/{boardId}를 구독합니다.
                        보드 참여 여부는 SUBSCRIBE에서 확인합니다.
                        저장이 커밋되면 {type, boardId, card}를 발행합니다.
                        type은 CARD_CREATED, CARD_UPDATED, CARD_MOVED 중 하나입니다.
                        card는 보드 상세의 카드와 같은 형식입니다.
                        카드 삭제가 커밋되면 {type: CARD_DELETED, boardId, cardId}를 발행합니다.
                        보드 삭제가 커밋되면 {type: BOARD_DELETED, boardId}를 발행합니다.
                        내 보드 목록은 본인만 구독할 수 있는 /topic/users/{userId}/boards에서 같은 삭제 이벤트를 받습니다.
                        새 멤버 입장이 커밋되면 {type: MEMBER_JOINED, boardId, member}를 발행합니다.
                        member는 보드 상세의 멤버와 같은 형식입니다.
                        """)
                .responses(new ApiResponses()
                        .addApiResponse("101", new ApiResponse().description("WebSocket 연결 전환"))
                        .addApiResponse("401", apiError("로그인이 필요합니다."))
                        .addApiResponse("403", new ApiResponse().description("온보딩 또는 동일 출처 확인 실패")));
    }

    private Operation kakaoRedirect(String summary, String destination) {
        return new Operation().summary(summary).addTagsItem("인증")
                .responses(new ApiResponses().addApiResponse("302", new ApiResponse().description(destination)
                        .addHeaderObject("Location", new Header().schema(new StringSchema()))));
    }

    private Parameter kakaoCallbackParameter(String name, String description) {
        return new Parameter().in("query").name(name).description(description).schema(new StringSchema());
    }

    private ApiResponse apiError(String description) {
        var schema = new Schema<>().$ref("#/components/schemas/ApiError");
        var json = new io.swagger.v3.oas.models.media.MediaType().schema(schema);
        return new ApiResponse().description(description)
                .content(new Content().addMediaType(MediaType.APPLICATION_JSON_VALUE, json));
    }
}
