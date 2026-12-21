package com.travelcanvas.backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test-db", "swagger"})
class SwaggerIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void describesMvcAndSecurityEndpointsAndKeepsCsrfEnabled() throws Exception {
        mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.csrfToken.name").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.components.schemas.ApiError.properties.code").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/csrf'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/csrf'].get.parameters").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.responses['201']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.security[0].csrfToken").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.requestBody.content"
                        + "['application/x-www-form-urlencoded'].schema.properties.loginId").exists())
                .andExpect(jsonPath("$.paths['/api/v1/me'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/me'].patch.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/me'].patch.security[0].csrfToken").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/me'].delete.responses['204']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/me'].delete.responses['400']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/me'].delete.security[0].csrfToken").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/me/onboarding'].post.security[0].csrfToken").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/logout'].post.responses['204']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards'].post.responses['201']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards'].post.security[0].csrfToken").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/boards'].post.responses['400']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/me/boards'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/places'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/places'].get.responses['401']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}/cards'].post.responses['201']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}/cards'].post.responses['400']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}/cards'].post.security[0].csrfToken").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}'].get.responses['403']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}'].get.responses['404']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}'].delete.responses['204']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}'].delete.responses['403']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}'].delete.responses['404']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}'].delete.security[0].csrfToken").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}/images'].post.requestBody.required").value(true))
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}/images'].post.requestBody.content"
                        + "['multipart/form-data'].schema.required[0]").value("file"))
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}/images'].post.requestBody.content"
                        + "['multipart/form-data'].schema.properties.file.format").value("binary"))
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}/images'].post.responses['201'].content"
                        + "['application/json'].schema").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}/images'].post.security[0].csrfToken").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/images/{imageId}'].get.responses['200'].content"
                        + "['image/webp']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/images/{imageId}'].get.responses['403']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}/arrangements'].post.responses['201']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}/candidate-sets'].post.responses['201']")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/candidate-sets/{candidateSetId}/constraints']"
                        + ".post.responses['201'].headers['X-Trace-Id'].schema.type").value("string"))
                .andExpect(jsonPath("$.paths['/api/v1/candidate-sets/{candidateSetId}/constraints']"
                        + ".post.responses['400'].description").value("ERR_VALIDATION"))
                .andExpect(jsonPath("$.paths['/api/v1/candidate-sets/{candidateSetId}/constraints']"
                        + ".post.responses['400'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/ApiError"))
                .andExpect(jsonPath("$.paths['/api/v1/candidate-sets/{candidateSetId}/constraints']"
                        + ".post.responses['409']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/constraints/{constraintId}'].patch.responses['400']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/candidate-sets/{candidateSetId}/itineraries']"
                        + ".post.responses['201']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/candidate-sets/{candidateSetId}/itineraries']"
                        + ".post.responses['422'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/PlanConflictResponse"))
                .andExpect(jsonPath("$.paths['/api/v1/candidate-sets/{candidateSetId}/itineraries']"
                        + ".post.responses['503'].description").value("ERR_ROUTING_UNAVAILABLE"))
                .andExpect(jsonPath("$.paths['/api/v1/itineraries/{itineraryId}/confirm']"
                        + ".post.responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/ItineraryConfirmationResponse"))
                .andExpect(jsonPath("$.paths['/api/v1/itineraries/{itineraryId}/confirm']"
                        + ".post.responses['409']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/constraints/{constraintId}'].patch.security[0].csrfToken")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/boards/{boardId}/arrangements'].post.security[0].csrfToken")
                        .isArray())
                .andExpect(jsonPath("$.paths['/oauth2/authorization/kakao']").doesNotExist())
                .andExpect(jsonPath("$.paths['/login/oauth2/code/kakao']").doesNotExist());
        mvc.perform(post("/api/v1/auth/login"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_CSRF_INVALID"));
    }
}
