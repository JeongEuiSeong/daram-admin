package com.daram.admin.management.mcpkey;

import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.AuditLogEntity;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.domain.UserStatus;
import com.daram.admin.management.repository.AuditLogRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.support.SessionFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 실제 필터 체인으로 MCP 키 경계를 검증한다. 필터를 통과한 요청은 /api/v1/mcp/projects 가 200으로 답한다.
 * 집계와 감사 제한이 컨텍스트에 남으므로 테스트마다 시계를 5분 앞으로 돌려 창을 비운다.
 * 감사 로그가 실제로 커밋되는지 보려고 클래스 트랜잭션을 쓰지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({SessionFixtures.class, McpKeyAuthFilterTest.ClockTestConfig.class})
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "daram.mcp.trusted-proxy-cidrs=10.42.0.0/16")
class McpKeyAuthFilterTest {

    private static final String PATH = "/api/v1/mcp/projects";
    private static final String P1 = "sample-service";
    private static final int PASSED = 200;

    @TestConfiguration
    static class ClockTestConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Instant.now());
        }
    }

    @Autowired private MockMvc mvc;
    @Autowired private MutableClock clock;
    @Autowired private SessionFixtures sessions;
    @Autowired private McpKeyRepository keyRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @MockitoSpyBean private McpKeyService keyService;
    @MockitoSpyBean private AuditLogService auditLogService;

    private UserEntity viewer;
    private IssuedMcpKey key;
    private long auditBaseline;

    @BeforeEach
    void setUp() {
        clock.advance(Duration.ofMinutes(5));
        viewer = userRepository.findByUsername("viewer1").orElseThrow();
        key = issue();
        auditBaseline = auditLogRepository.findAll().stream().mapToLong(AuditLogEntity::getId).max().orElse(0);
    }

    @AfterEach
    void tearDown() {
        keyRepository.deleteAll(keyRepository.findByUserIdOrderByCreatedAtDesc(viewer.getId()));
        UserEntity u = userRepository.findById(viewer.getId()).orElseThrow();
        u.setStatus(UserStatus.ACTIVE);
        u.setMustChangePassword(false);
        userRepository.saveAndFlush(u);
    }

    private IssuedMcpKey issue() {
        return keyService.issue(viewer.getId(), "보고서용", Set.of(P1), null, "viewer1");
    }

    private static String wrongSecret(IssuedMcpKey k) {
        return "dmk_" + k.prefix() + "_" + "A".repeat(32);
    }

    private static MockHttpServletRequestBuilder from(MockHttpServletRequestBuilder b, String ip) {
        return b.with(r -> {
            r.setRemoteAddr(ip);
            return r;
        });
    }

    private static MockHttpServletRequestBuilder bearer(String token) {
        return get(PATH).header("Authorization", "Bearer " + token);
    }

    private ResultActions expect401Invalid(MockHttpServletRequestBuilder b) throws Exception {
        return mvc.perform(b).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("MCP_KEY_INVALID"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    private void expect429(MockHttpServletRequestBuilder b) throws Exception {
        mvc.perform(b).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("MCP_KEY_RATE_LIMITED"));
    }

    private void expectPassed(MockHttpServletRequestBuilder b) throws Exception {
        mvc.perform(b).andExpect(status().is(PASSED));
    }

    private List<AuditLogEntity> audits(String action) {
        return auditLogRepository.findAll().stream()
                .filter(a -> a.getId() > auditBaseline && a.getAction().equals(action)).toList();
    }

    @Test
    @DisplayName("키가 없으면 401")
    void noKeyIs401() throws Exception {
        expect401Invalid(get(PATH));
        expect401Invalid(get("/api/v1/mcp"));
        expect401Invalid(get(PATH).header("Authorization", "Bearer   "));
        expect401Invalid(get(PATH).header("Authorization", "Basic " + key.rawKey()));
        expect401Invalid(options(PATH));
    }

    @Test
    @DisplayName("유효한 키는 통과하고 위임 주체가 요청에 실린다")
    void validKeyPassesWithPrincipal() throws Exception {
        MvcResult r = mvc.perform(bearer(key.rawKey())).andExpect(status().is(PASSED)).andReturn();
        assertThat(McpKeyAuthFilter.principal(r.getRequest()).orElseThrow().credentialId()).isEqualTo(key.id());
        assertThat(audits("MCP_KEY_AUTH_FAILED")).isEmpty();
        assertThat(audits("MCP_KEY_ACCESS_DENIED")).isEmpty();
    }

    @Test
    @DisplayName("관리자 세션만으로는 MCP 경로에 들어갈 수 없다")
    void sessionAloneIs401OnMcpPath() throws Exception {
        expect401Invalid(get(PATH).session(sessions.loginAs("admin")));
    }

    @Test
    @DisplayName("인코딩된 경로도 필터를 거치며 관리자 세션만으로는 핸들러에 닿지 않는다")
    void encodedPathWithSessionOnlyIs401() throws Exception {
        for (String path : List.of("/api/v1/mc%70/projects", "/api/v1/%6Dcp/projects", "/%61pi/v1/mcp/projects",
                "/api/v1/mcp/projects/")) {
            MvcResult r = expect401Invalid(get(URI.create(path)).session(sessions.loginAs("admin"))).andReturn();
            assertThat(r.getHandler()).as(path).isNull();
        }
    }

    @Test
    @DisplayName("유효한 키라도 인코딩된 경로로는 데이터를 받지 못한다(fail-closed)")
    void validKeyOnEncodedPathGetsNoData() throws Exception {
        MvcResult r = mvc.perform(get(URI.create("/api/v1/mc%70/projects")).header("Authorization", "Bearer " + key.rawKey()))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isNotEqualTo(200);
        assertThat(r.getResponse().getContentAsString()).doesNotContain("projectKey").doesNotContain(P1);
    }

    @Test
    @DisplayName("키는 세션용 API에서 통하지 않는다")
    void keyRejectedOnSessionApi() throws Exception {
        for (String path : List.of("/api/v1/projects", "/api/v1/auth/me/mcp-keys")) {
            mvc.perform(get(path).header("Authorization", "Bearer " + key.rawKey()))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
        }
    }

    @Test
    @DisplayName("소문자 bearer와 여러 칸 공백은 허용하되 dk_ 키는 거부한다")
    void bearerParsingIsLenientButPrefixStrict() throws Exception {
        expectPassed(get(PATH).header("authorization", "bearer  " + key.rawKey()));
        expectPassed(get(PATH).header("Authorization", "BEARER " + key.rawKey() + " "));
        expect401Invalid(bearer(key.rawKey().replaceFirst("dmk_", "dk_")));
    }

    @Test
    @DisplayName("키 주인의 계정 상태는 요청마다 확인한다")
    void lockedOwnerIs401() throws Exception {
        expectPassed(bearer(key.rawKey()));
        UserEntity u = userRepository.findById(viewer.getId()).orElseThrow();
        u.setStatus(UserStatus.LOCKED);
        userRepository.saveAndFlush(u);

        // 실패로 세지 않으므로 20회를 넘겨도 429가 아니라 계속 401이고, 감사는 1분에 1건이다.
        for (int i = 0; i < 21; i++) {
            mvc.perform(bearer(key.rawKey())).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("ACCOUNT_LOCKED"));
        }
        assertThat(audits("MCP_KEY_ACCESS_DENIED")).singleElement().satisfies(a -> {
            assertThat(a.getOperator()).isEqualTo("viewer1 (MCP 키 dmk_" + key.prefix() + ")");
            assertThat(a.getDetailJson()).contains("ACCOUNT_LOCKED");
            assertThat(a.getStatusCode()).isEqualTo(401);
        });
        assertThat(audits("MCP_KEY_AUTH_FAILED")).isEmpty();
    }

    @Test
    @DisplayName("비밀번호 변경이 필요한 계정의 키는 401")
    void mustChangePasswordOwnerIs401() throws Exception {
        UserEntity u = userRepository.findById(viewer.getId()).orElseThrow();
        u.setMustChangePassword(true);
        userRepository.saveAndFlush(u);
        mvc.perform(bearer(key.rawKey())).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("PASSWORD_CHANGE_REQUIRED"));
    }

    @Test
    @DisplayName("reports:read 범위가 없는 키는 403")
    void missingScopeIs403() throws Exception {
        McpKeyEntity e = keyRepository.findById(key.id()).orElseThrow();
        e.setScopes(new HashSet<>(Set.of("other:read")));
        keyRepository.saveAndFlush(e);
        mvc.perform(bearer(key.rawKey())).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("SCOPE_NOT_GRANTED"));
        assertThat(audits("MCP_KEY_ACCESS_DENIED")).hasSize(1);
        assertThat(keyRepository.findById(key.id()).orElseThrow().getLastUsedAt()).isNull();
    }

    @Test
    @DisplayName("키별 분당 60회까지 통과하고 61번째는 429, 1분 뒤 다시 통과한다")
    void rateLimitAfter60PerMinute() throws Exception {
        IssuedMcpKey other = issue();
        for (int i = 0; i < 60; i++) {
            expectPassed(bearer(key.rawKey()));
        }
        expect429(bearer(key.rawKey()));
        expectPassed(bearer(other.rawKey()));
        clock.advance(Duration.ofMinutes(1));
        expectPassed(bearer(key.rawKey()));
    }

    @Test
    @DisplayName("같은 prefix로 20번 실패하면 IP를 바꿔도, 맞는 키여도 그 1분 동안 429")
    void repeatedFailuresBlockPrefix() throws Exception {
        for (int i = 0; i < 20; i++) {
            expect401Invalid(from(bearer(wrongSecret(key)), "198.51.100." + i));
        }
        expect429(from(bearer(wrongSecret(key)), "198.51.100.100"));
        expect429(from(bearer(key.rawKey()), "198.51.100.101"));
        expectPassed(from(bearer(issue().rawKey()), "198.51.100.101"));
        clock.advance(Duration.ofMinutes(1));
        expectPassed(from(bearer(key.rawKey()), "198.51.100.101"));
    }

    @Test
    @DisplayName("같은 IP에서 20번 실패하면 맞는 키여도 그 1분 동안 429이고 다른 IP는 영향이 없다")
    void repeatedFailuresBlockIp() throws Exception {
        for (int i = 0; i < 20; i++) {
            expect401Invalid(from(i % 2 == 0 ? get(PATH) : bearer("garbage" + i), "198.51.100.7"));
        }
        expect429(from(get(PATH), "198.51.100.7"));
        expect429(from(bearer(key.rawKey()), "198.51.100.7"));
        expectPassed(from(bearer(key.rawKey()), "198.51.100.8"));
        clock.advance(Duration.ofMinutes(1));
        expectPassed(from(bearer(key.rawKey()), "198.51.100.7"));
    }

    @Test
    @DisplayName("같은 프록시 뒤의 팀원은 실제 IP로 따로 집계된다")
    void failuresCountedPerResolvedIp() throws Exception {
        for (int i = 0; i < 20; i++) {
            expect401Invalid(from(get(PATH), "10.42.0.7").header("X-Forwarded-For", i + ".2.3.4, 203.0.113.7"));
        }
        expect429(from(bearer(key.rawKey()), "10.42.0.7").header("X-Forwarded-For", "203.0.113.7"));
        expectPassed(from(bearer(key.rawKey()), "10.42.0.7").header("X-Forwarded-For", "203.0.113.8"));
    }

    @Test
    @DisplayName("마지막 사용 IP는 해석된 클라이언트 주소로 남고 로그인 시각은 그대로다")
    void touchRecordsResolvedIp() throws Exception {
        Instant loginBefore = viewer.getLastLoginAt();
        expectPassed(from(bearer(key.rawKey()), "10.42.0.7").header("X-Forwarded-For", "1.2.3.4, 203.0.113.7"));
        McpKeyEntity e = keyRepository.findById(key.id()).orElseThrow();
        assertThat(e.getLastUsedIp()).isEqualTo("203.0.113.7");
        assertThat(e.getLastUsedAt()).isNotNull();
        assertThat(userRepository.findById(viewer.getId()).orElseThrow().getLastLoginAt()).isEqualTo(loginBefore);
    }

    @Test
    @DisplayName("인증 실패 감사는 IP와 prefix당 1분에 1건이고 원문 키는 어디에도 남지 않는다")
    void failureAuditThrottledWithoutSecret(CapturedOutput output) throws Exception {
        String secret = "Zz9".repeat(10) + "Qq";
        String raw = "dmk_" + key.prefix() + "_" + secret;
        for (int i = 0; i < 3; i++) {
            expect401Invalid(from(bearer(raw), "198.51.100.9").header("User-Agent", "u".repeat(3000)));
        }
        assertThat(audits("MCP_KEY_AUTH_FAILED")).singleElement().satisfies(a -> {
            assertThat(a.getDetailJson()).contains(key.prefix()).doesNotContain(secret);
            assertThat(a.getClientIp()).isEqualTo("198.51.100.9");
        });
        assertThat(output.getAll()).doesNotContain(secret);
        clock.advance(Duration.ofMinutes(1));
        expect401Invalid(from(bearer(raw), "198.51.100.9"));
        assertThat(audits("MCP_KEY_AUTH_FAILED")).hasSize(2);
    }

    @Test
    @DisplayName("감사 기록이 실패해도 거부는 그대로다")
    void auditFailureKeepsDenial() throws Exception {
        doThrow(new DataAccessResourceFailureException("audit down")).when(auditLogService).logWithContext(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        expect401Invalid(bearer(wrongSecret(key)));
        UserEntity u = userRepository.findById(viewer.getId()).orElseThrow();
        u.setStatus(UserStatus.LOCKED);
        userRepository.saveAndFlush(u);
        mvc.perform(bearer(key.rawKey())).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("ACCOUNT_LOCKED"));
    }

    @Test
    @DisplayName("키 저장소 장애는 503이며 실패 횟수로 세지 않는다")
    void storeFailureIs503() throws Exception {
        doThrow(new DataAccessResourceFailureException("db down")).when(keyService).authenticate(anyString());
        for (int i = 0; i < 21; i++) {
            mvc.perform(bearer(key.rawKey())).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.error").value("MCP_KEY_UNAVAILABLE"));
        }
    }

    @Test
    @DisplayName("마지막 사용 기록이 실패해도 요청은 통과한다")
    void touchFailureDoesNotBlock() throws Exception {
        doThrow(new DataAccessResourceFailureException("db down")).when(keyService).touch(eq(key.id()), any(), any());
        expectPassed(bearer(key.rawKey()));
    }
}
