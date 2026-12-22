package com.daram.admin.management.security;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.service.AuthService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 로그인 없이 열리는 경로, 프레임 정책, 세션 쿠키를 쓰는 쓰기 요청의 출처 검사를 고정한다. */
@SpringBootTest(properties = "management.endpoint.health.probes.enabled=true") // 운영(k8s 프로필)과 같게
@AutoConfigureMockMvc
class SecurityHardeningTest {

    private static final String LOGOUT = "/api/v1/auth/logout";

    @Autowired private MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
    void healthStaysPublicForProbes(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator", "/actuator/info", "/actuator/env", "/actuator/heapdump",
            "/h2-console", "/h2-console/login.do"})
    void otherOperationalPathsAreDenied(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isForbidden());
    }

    @Test
    void framesAreLimitedToTheSameOrigin() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(header().string("X-Frame-Options", "SAMEORIGIN"));
    }

    /** 폼 전송은 preflight 없이 바로 오므로 본 요청 자체가 거부돼야 한다. 하위 도메인은 SameSite=Lax 로 막히지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"http://evil.example", "http://sibling.localhost", "https://localhost", "null"})
    void sessionWriteFromAnotherOriginIsRejectedBeforeItRuns(String origin) throws Exception {
        MockHttpSession session = adminSession();

        mvc.perform(post(LOGOUT).session(session)
                        .header(HttpHeaders.ORIGIN, origin)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(status().isForbidden());

        assertThat(session.isInvalid()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost", "http://localhost:3000"})
    void sessionWriteFromTheConsoleIsAccepted(String origin) throws Exception {
        MockHttpSession session = adminSession();

        mvc.perform(post(LOGOUT).session(session).header(HttpHeaders.ORIGIN, origin))
                .andExpect(status().isOk());

        assertThat(session.isInvalid()).isTrue();
    }

    private static MockHttpSession adminSession() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(AuthService.SESSION_USER_KEY, AuthDto.LoginSuccessResponse.builder()
                .userId(1L).username("admin").role(RoleType.SUPER_ADMIN).build());
        return session;
    }
}
