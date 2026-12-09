package com.daram.admin.management.security;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.ApiCallRecordEntity;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.repository.ApiCallRecordRepository;
import com.daram.admin.management.repository.AuditLogRepository;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.support.SessionFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
class ProjectAccessInterceptorTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private SessionFixtures fixtures;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private ProjectMemberRepository memberRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ApiCallRecordRepository recordRepository;
    @Autowired
    private AuditLogRepository auditLogRepository;

    private Long op1Id;

    @BeforeEach
    void setUp() {
        op1Id = userRepository.findByUsername("operator1").orElseThrow().getId();
        // operator1은 p-other의 멤버가 아니다.
        projectRepository.saveAndFlush(ProjectEntity.builder()
                .projectKey("p-other").name("Other Project").build());
    }

    private MockHttpSession loginAs(String username) {
        return fixtures.loginAs(username);
    }

    private void archive(String projectKey) {
        ProjectEntity p = projectRepository.findByProjectKey(projectKey).orElseThrow();
        p.setStatus(ProjectStatus.ARCHIVED);
        p.setArchivedAt(Instant.now());
        p.setArchivedBy("test");
        projectRepository.saveAndFlush(p);
    }

    @Test
    @DisplayName("멤버가 아닌 프로젝트는 403 + PROJECT_ACCESS_DENIED 감사 로그")
    void nonMemberIsDenied() throws Exception {
        long before = countDeniedLogs();
        mvc.perform(get("/api/v1/secrets/p-other/DEV").session(loginAs("operator1")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").exists());
        assertThat(countDeniedLogs()).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("VIEWER는 읽기만 가능하고 쓰기는 403")
    void viewerCanReadButNotWrite() throws Exception {
        mvc.perform(get("/api/v1/secrets/sample-service/DEV").session(loginAs("viewer1")))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/configs/sample-service/DEV/validate").session(loginAs("viewer1")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("OPERATOR는 쓰기 가능")
    void operatorCanWrite() throws Exception {
        mvc.perform(post("/api/v1/configs/sample-service/DEV/validate").session(loginAs("operator1")))
                .andExpect(status().is(not(403)));
    }

    @Test
    @DisplayName("쿼리 파라미터 projectKey도 검사한다")
    void queryParamProjectKeyIsChecked() throws Exception {
        mvc.perform(get("/api/v1/monitoring/summary")
                        .param("projectKey", "p-other").param("envType", "DEV")
                        .session(loginAs("operator1")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/monitoring/summary")
                        .param("projectKey", "sample-service").param("envType", "DEV")
                        .session(loginAs("operator1")))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("projectKey 파라미터를 여러 개 보내 판정을 흐리면 403")
    void duplicatedProjectKeyParamIsDenied() throws Exception {
        mvc.perform(get("/api/v1/monitoring/summary")
                        .param("projectKey", "sample-service", "p-other").param("envType", "DEV")
                        .session(loginAs("operator1")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("projectKey를 선언하지 않은 핸들러에 쿼리 projectKey를 덧붙여도 우회되지 않는다")
    void foreignProjectKeyParamDoesNotBypassAgnosticCheck() throws Exception {
        mvc.perform(get("/api/v1/audit-logs").param("projectKey", "sample-service")
                        .session(loginAs("operator1")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("@ProjectScoped resolver로 레코드의 프로젝트를 검사한다")
    void resolverChecksPayloadRecordProject() throws Exception {
        Long otherId = saveRecord("p-other");
        mvc.perform(get("/api/v1/monitoring/records/{id}/payload", otherId).session(loginAs("operator1")))
                .andExpect(status().isForbidden());
        Long ownId = saveRecord("sample-service");
        mvc.perform(get("/api/v1/monitoring/records/{id}/payload", ownId).session(loginAs("operator1")))
                .andExpect(status().is(not(403)));
        mvc.perform(get("/api/v1/monitoring/records/{id}/payload", 987654321L).session(loginAs("operator1")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("보관된 프로젝트는 멤버도 403")
    void archivedProjectIsDeniedForMembers() throws Exception {
        archive("sample-service");
        mvc.perform(get("/api/v1/secrets/sample-service/DEV").session(loginAs("operator1")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("SUPER_ADMIN의 보관 프로젝트 쓰기는 409, 읽기는 허용")
    void superAdminWriteOnArchivedProjectIsConflict() throws Exception {
        archive("sample-service");
        mvc.perform(post("/api/v1/configs/sample-service/DEV/validate").session(loginAs("admin")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("PROJECT_ARCHIVED"));
        mvc.perform(get("/api/v1/secrets/sample-service/DEV").session(loginAs("admin")))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("SUPER_ADMIN은 멤버십 없이도 모든 프로젝트 접근")
    void superAdminBypassesMembership() throws Exception {
        mvc.perform(get("/api/v1/secrets/p-other/DEV").session(loginAs("admin")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/audit-logs").session(loginAs("admin")))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("감사 로그 등 전역 관리 API는 SUPER_ADMIN 전용")
    void auditLogsAreSuperAdminOnly() throws Exception {
        mvc.perform(get("/api/v1/audit-logs").session(loginAs("operator1")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/auth/groups").session(loginAs("operator1")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/auth/page-access-logs").session(loginAs("operator1")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/users/{id}/unlock", op1Id).session(loginAs("operator1")))
                .andExpect(status().isForbidden());
        // 프로젝트 생성은 /api/v1/admin/projects(SUPER_ADMIN 전용)로 이동 — 기존 POST /api/v1/projects 는 제거됨(405)
        mvc.perform(post("/api/v1/projects").contentType("application/json").content("{}")
                        .session(loginAs("operator1")))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    @DisplayName("/api/v1/admin/** 는 비 SUPER_ADMIN에게 프로젝트 검사 이전에 403")
    void adminPathsAreSuperAdminOnly() throws Exception {
        // operator1은 sample-service의 OPERATOR지만 관리자 경로는 거부된다.
        mvc.perform(get("/api/v1/admin/projects/sample-service/members").session(loginAs("operator1")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("전역 허용 목록은 비 SUPER_ADMIN에게 통과")
    void globalAllowlistPasses() throws Exception {
        mvc.perform(get("/api/v1/projects").session(loginAs("viewer1")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/projects/sample-service").session(loginAs("viewer1")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/projects/p-other").session(loginAs("viewer1")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/batches/cron-preview").param("cron", "0 0 * * * *")
                        .session(loginAs("viewer1")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/users").session(loginAs("operator1")))
                .andExpect(status().is(not(403)));
    }

    @Test
    @DisplayName("미인증 요청은 401")
    void unauthenticatedIs401() throws Exception {
        mvc.perform(get("/api/v1/secrets/sample-service/DEV"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("멤버십 회수는 같은 세션에서도 즉시 반영")
    void revokedMemberIsDeniedImmediatelyWithSameSession() throws Exception {
        MockHttpSession s = loginAs("operator1");
        mvc.perform(get("/api/v1/secrets/sample-service/DEV").session(s)).andExpect(status().isOk());
        memberRepository.delete(memberRepository.findByProjectKeyAndUserId("sample-service", op1Id).orElseThrow());
        memberRepository.flush();
        mvc.perform(get("/api/v1/secrets/sample-service/DEV").session(s)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("대소문자 변형·미존재 projectKey는 403")
    void unknownOrCaseVariantProjectKeyIsDenied() throws Exception {
        mvc.perform(get("/api/v1/secrets/SAMPLE-SERVICE/DEV").session(loginAs("operator1")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/secrets/no-such/DEV").session(loginAs("operator1")))
                .andExpect(status().isForbidden());
    }

    private Long saveRecord(String projectKey) {
        return recordRepository.saveAndFlush(ApiCallRecordEntity.builder()
                .correlationId("corr-" + projectKey)
                .projectKey(projectKey)
                .envType(EnvironmentType.DEV)
                .systemId("sys").apiId("api").httpMethod("GET").endpoint("/x")
                .statusCode(200).responseTimeMs(1L).isSuccess(true)
                .build()).getId();
    }

    private long countDeniedLogs() {
        return auditLogRepository.findAll().stream()
                .filter(l -> "PROJECT_ACCESS_DENIED".equals(l.getAction()))
                .count();
    }
}
