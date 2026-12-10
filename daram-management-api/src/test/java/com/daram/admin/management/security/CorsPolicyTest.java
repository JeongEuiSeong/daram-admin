package com.daram.admin.management.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.cors.CorsConfiguration;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 관리 API CORS 정책: 자격증명(세션 쿠키) 허용과 함께 출처를 화이트리스트로 제한한다.
 * 기본값(application.yml)은 로컬 Vite 개발 서버(http://localhost:3000)만 허용한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CorsPolicyTest {

    private static final String PROJECTS = "/api/v1/projects";
    private static final String DEV_ORIGIN = "http://localhost:3000";
    private static final String EVIL_ORIGIN = "http://evil.example";

    @Autowired private MockMvc mvc;

    @Test
    void preflightFromAllowedOriginIsAcceptedWithCredentials() throws Exception {
        mvc.perform(options(PROJECTS)
                        .header(HttpHeaders.ORIGIN, DEV_ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, DEV_ORIGIN))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
    }

    @Test
    void preflightFromUnknownOriginIsRejected() throws Exception {
        mvc.perform(options(PROJECTS)
                        .header(HttpHeaders.ORIGIN, EVIL_ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void actualRequestFromUnknownOriginIsRejected() throws Exception {
        mvc.perform(get(PROJECTS).header(HttpHeaders.ORIGIN, EVIL_ORIGIN))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void sameOriginRequestWithoutOriginHeaderIsUnaffected() throws Exception {
        // 운영(lab)은 UI와 API가 같은 출처라 CORS 요청이 아니다. SDK 서버 간 호출도 Origin 헤더가 없다.
        mvc.perform(get("/api/v1/sync/version?projectKey=sample-service&envType=DEV"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void emptyAllowListRejectsEveryCrossOrigin() {
        CorsConfiguration config = SecurityConfig.corsConfigurationSource(new CorsProperties(List.of()))
                .getCorsConfiguration(new MockHttpServletRequest("OPTIONS", PROJECTS));
        assertThat(config).isNotNull();
        assertThat(config.checkOrigin(DEV_ORIGIN)).isNull();
        assertThat(config.checkOrigin(EVIL_ORIGIN)).isNull();
    }

    @Test
    void wildcardIsNeverAcceptedAsAnAllowedOrigin() {
        CorsConfiguration config = SecurityConfig.corsConfigurationSource(new CorsProperties(List.of("*", DEV_ORIGIN)))
                .getCorsConfiguration(new MockHttpServletRequest("OPTIONS", PROJECTS));
        assertThat(config).isNotNull();
        assertThat(config.checkOrigin(EVIL_ORIGIN)).isNull();
        assertThat(config.checkOrigin(DEV_ORIGIN)).isEqualTo(DEV_ORIGIN);
    }

    @Test
    void blankPropertyBindsToEmptyAllowList() {
        // application-k8s.yml 의 ${DARAM_CORS_ALLOWED_ORIGINS:} 기본값(빈 문자열)이 "모두 거부"가 되는지 확인
        CorsProperties props = new Binder(new MapConfigurationPropertySource(
                Map.of("daram.security.cors.allowed-origins", "")))
                .bindOrCreate("daram.security.cors", CorsProperties.class);
        assertThat(props.allowedOrigins()).isEmpty();
    }

    @Test
    void commaSeparatedPropertyBindsTrimmedOrigins() {
        CorsProperties props = new Binder(new MapConfigurationPropertySource(
                Map.of("daram.security.cors.allowed-origins", "http://a.example, http://b.example")))
                .bindOrCreate("daram.security.cors", CorsProperties.class);
        assertThat(props.allowedOrigins()).containsExactly("http://a.example", "http://b.example");
    }
}
