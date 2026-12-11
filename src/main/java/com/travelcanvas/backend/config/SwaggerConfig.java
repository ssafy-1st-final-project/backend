package com.travelcanvas.backend.config;

import com.travelcanvas.backend.exception.ApiError;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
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
    OpenApiCustomizer authFilterEndpoints() {
        return api -> {
            ModelConverters.getInstance(true).readAll(ApiError.class).forEach(api.getComponents()::addSchemas);
            // Spring Security handles these routes before Spring MVC.
            api.path("/api/v1/auth/login", new PathItem().post(localLogin()));
            api.path("/api/v1/logout", new PathItem().post(csrfProtectedPost("로그아웃", "현재 세션을 종료했습니다.")));

            var registration = api.getPaths().get("/api/v1/auth/register").getPost();
            registration.addSecurityItem(new SecurityRequirement().addList(CSRF_SCHEME));
            registration.getResponses().addApiResponse("400", apiError("가입 입력을 확인해 주세요."))
                    .addApiResponse("403", apiError("CSRF 토큰이 없거나 유효하지 않습니다."))
                    .addApiResponse("409", apiError("이미 사용 중인 아이디입니다."));
        };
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

    private ApiResponse apiError(String description) {
        var schema = new Schema<>().$ref("#/components/schemas/ApiError");
        var json = new io.swagger.v3.oas.models.media.MediaType().schema(schema);
        return new ApiResponse().description(description)
                .content(new Content().addMediaType(MediaType.APPLICATION_JSON_VALUE, json));
    }
}
