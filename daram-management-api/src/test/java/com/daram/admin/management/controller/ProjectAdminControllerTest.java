package com.daram.admin.management.controller;

import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.support.SessionFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.mockito.Mockito.when;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
class ProjectAdminControllerTest {

    @Autowired private MockMvc mvc;
    @Autowired private org.springframework.web.context.WebApplicationContext context;
    @Autowired private SessionFixtures fixtures;
    @Autowired private ProjectRepository projectRepository;

    @Autowired private com.daram.admin.management.repository.AuditLogRepository auditLogRepository;
    @org.springframework.boot.test.mock.mockito.MockBean private java.time.Clock clock;
    @org.springframework.boot.test.mock.mockito.SpyBean private com.daram.admin.management.service.AuthService authService;

    private String wrongOtp() {
        return String.format("%06d", (com.daram.admin.management.security.totp.TotpUtil.generateCurrentCode("JBSWY3DPEHPK3PXP") + 7) % 1_000_000);
    }

    private String validOtp() {
        return String.format("%06d", com.daram.admin.management.security.totp.TotpUtil.generateCurrentCode("JBSWY3DPEHPK3PXP"));
    }

    /**
     * 자동 구성과 같은 필터·커스터마이저를 쓰되 요청 기록(print)만 끈 MockMvc.
     * 기본 MockMvc 는 요청마다 세션 속성을 읽어 기록하는데, 병렬 요청 중 다른 요청이 같은 세션을
     * 무효화하면 그 기록 단계에서 IllegalStateException 이 나 테스트가 간헐적으로 실패한다.
     */
    private MockMvc mockMvcWithoutPrinting() {
        var builder = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context);
        context.getBeanProvider(org.springframework.boot.test.autoconfigure.web.servlet.MockMvcBuilderCustomizer.class)
                .orderedStream()
                .filter(c -> !(c instanceof org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer))
                .forEach(c -> c.customize(builder));
        var defaults = new org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer(context);
        defaults.setAddFilters(true);
        defaults.setPrint(org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE);
        defaults.customize(builder);
        return builder.build();
    }

    private void archivedLongAgo(String key) {
        projectRepository.saveAndFlush(ProjectEntity.builder().projectKey(key).name(key)
                .status(com.daram.admin.management.domain.ProjectStatus.ARCHIVED)
                .archivedAt(java.time.Instant.now().minus(java.time.Duration.ofDays(8))).archivedBy("admin").build());
    }

    private org.springframework.test.web.servlet.ResultActions deleteWith(
            org.springframework.mock.web.MockHttpSession s, String key, String otp) throws Exception {
        return deleteWith(mvc, s, key, otp);
    }

    private org.springframework.test.web.servlet.ResultActions deleteWith(
            MockMvc mvc, org.springframework.mock.web.MockHttpSession s, String key, String otp) throws Exception {
        return mvc.perform(delete("/api/v1/admin/projects/" + key).session(s).contentType(MediaType.APPLICATION_JSON)
                .content("{\"confirmProjectKey\":\"" + key + "\",\"otpCode\":\"" + otp + "\"}"));
    }

    @Test
    @DisplayName("재인증 OTP 5회 연속 실패 시 세션 파기 + REAUTH_OTP_LOCKOUT, 이후 요청은 401")
    void fiveWrongOtpsInvalidateSession() throws Exception {
        archivedLongAgo("p-brute");
        var admin = fixtures.loginAs("admin");
        for (int i = 0; i < 4; i++) {
            deleteWith(admin, "p-brute", wrongOtp()).andExpect(status().isConflict());
        }
        deleteWith(admin, "p-brute", wrongOtp()).andExpect(status().isLocked())
                .andExpect(jsonPath("$.error").value("REAUTH_OTP_LOCKOUT"));
        org.assertj.core.api.Assertions.assertThat(admin.isInvalid()).isTrue();
        org.assertj.core.api.Assertions.assertThat(auditLogRepository.findAll().stream()
                .filter(a -> a.getAction().equals("REAUTH_OTP_LOCKOUT") && a.getTargetId().equals("p-brute")).count())
                .isEqualTo(1);
        // 올바른 OTP 여도 파기된 세션으로는 삭제 불가
        deleteWith(admin, "p-brute", validOtp()).andExpect(status().isUnauthorized());
        org.assertj.core.api.Assertions.assertThat(projectRepository.existsByProjectKey("p-brute")).isTrue();
    }

    @Test
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    @DisplayName("병렬 20개 잘못된 OTP 삭제 요청: OTP 검증은 최대 5회, 잠금 감사 로그는 정확히 1건")
    void parallelWrongOtpsVerifyAtMostFiveTimes() throws Exception {
        // 다른 스레드(MockMvc 워커)에서 보이도록 커밋되는 데이터 사용 (클래스 @Transactional 해제)
        archivedLongAgo("p-conc");
        try {
            var admin = fixtures.loginAs("admin");
            String otp = wrongOtp();
            MockMvc quietMvc = mockMvcWithoutPrinting();
            int n = 20;
            var pool = java.util.concurrent.Executors.newFixedThreadPool(n);
            var start = new java.util.concurrent.CountDownLatch(1);
            java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return deleteWith(quietMvc, admin, "p-conc", otp).andReturn().getResponse().getStatus();
                }));
            }
            java.util.List<Integer> statuses = new java.util.ArrayList<>();
            try {
                start.countDown();
                for (var f : results) {
                    statuses.add(f.get(30, java.util.concurrent.TimeUnit.SECONDS));
                }
            } finally {
                pool.shutdownNow();
            }

            org.mockito.Mockito.verify(authService, org.mockito.Mockito.atMost(5))
                    .verifyOtpForReauth(org.mockito.ArgumentMatchers.eq("admin"), org.mockito.ArgumentMatchers.anyString());
            org.assertj.core.api.Assertions.assertThat(statuses).allMatch(s -> s == 409 || s == 423 || s == 401);
            org.assertj.core.api.Assertions.assertThat(statuses.stream().filter(s -> s == 409).count()).isLessThanOrEqualTo(5);
            org.assertj.core.api.Assertions.assertThat(auditLogRepository.findAll().stream()
                    .filter(a -> a.getAction().equals("REAUTH_OTP_LOCKOUT") && a.getTargetId().equals("p-conc")).count())
                    .isEqualTo(1);
            org.assertj.core.api.Assertions.assertThat(projectRepository.existsByProjectKey("p-conc")).isTrue();
        } finally {
            projectRepository.findByProjectKey("p-conc").ifPresent(projectRepository::delete);
            // setUp 의 p-other 도 이 테스트에서는 커밋되므로 정리
            projectRepository.findByProjectKey("p-other").ifPresent(projectRepository::delete);
        }
    }

    @Test
    @DisplayName("재인증 성공 시 실패 카운터가 초기화된다 (4회 실패 + 성공 + 4회 실패는 잠기지 않음)")
    void successfulReauthResetsCounter() throws Exception {
        archivedLongAgo("p-ok");
        archivedLongAgo("p-ok2");
        var admin = fixtures.loginAs("admin");
        for (int i = 0; i < 4; i++) {
            deleteWith(admin, "p-ok", wrongOtp()).andExpect(status().isConflict());
        }
        deleteWith(admin, "p-ok", validOtp()).andExpect(status().isOk());
        for (int i = 0; i < 4; i++) {
            deleteWith(admin, "p-ok2", wrongOtp()).andExpect(status().isConflict());
        }
        org.assertj.core.api.Assertions.assertThat(admin.isInvalid()).isFalse();
    }

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenAnswer(i -> java.time.Instant.now());
        when(clock.getZone()).thenReturn(java.time.ZoneOffset.UTC);
        projectRepository.saveAndFlush(ProjectEntity.builder().projectKey("p-other").name("Other").build());
    }

    @Test
    @DisplayName("OPERATOR 는 /api/v1/admin/projects 접근 시 403")
    void operatorCannotCallAdminProjects() throws Exception {
        mvc.perform(get("/api/v1/admin/projects").session(fixtures.loginAs("operator1")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/projects").session(fixtures.loginAs("operator1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"projectKey\":\"p-x1\",\"name\":\"x\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/admin/projects/sample-service").session(fixtures.loginAs("operator1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmProjectKey\":\"sample-service\",\"otpCode\":\"000000\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("프로젝트 목록은 멤버십으로 필터링된다 (operator1 은 p-other 미포함, admin 은 전체)")
    void listProjectsFiltersByMembership() throws Exception {
        mvc.perform(get("/api/v1/projects").session(fixtures.loginAs("operator1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].projectKey", hasItem("sample-service")))
                .andExpect(jsonPath("$[*].projectKey", not(hasItem("p-other"))));
        mvc.perform(get("/api/v1/projects").session(fixtures.loginAs("admin")))
                .andExpect(jsonPath("$[*].projectKey", hasItem("p-other")));
        mvc.perform(get("/api/v1/projects/p-other").session(fixtures.loginAs("operator1")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("SUPER_ADMIN 생성/보관/복구/미리보기 흐름과 오류 매핑(400/409)")
    void superAdminLifecycleAndErrorMapping() throws Exception {
        var admin = fixtures.loginAs("admin");
        mvc.perform(post("/api/v1/admin/projects").session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"projectKey\":\"p-ctl\",\"name\":\"Ctl\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.projectKey").value("p-ctl"));
        mvc.perform(post("/api/v1/admin/projects").session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"projectKey\":\"BAD\",\"name\":\"x\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/admin/projects/p-ctl/archive").session(admin)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/projects/p-ctl/deletion-preview").session(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deletable").value(false));
        mvc.perform(delete("/api/v1/admin/projects/p-ctl").session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmProjectKey\":\"p-ctl\",\"otpCode\":\"000000\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v1/admin/projects/p-ctl/restore").session(admin)).andExpect(status().isOk());
    }
}
