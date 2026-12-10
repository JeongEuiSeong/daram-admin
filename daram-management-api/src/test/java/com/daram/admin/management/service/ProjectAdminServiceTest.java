package com.daram.admin.management.service;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.domain.RuntimeInstanceEntity;
import com.daram.admin.management.dto.ProjectDto.CreateProjectRequest;
import com.daram.admin.management.dto.ProjectDto.DeleteProjectRequest;
import com.daram.admin.management.dto.ProjectDto.DeletionPreview;
import com.daram.admin.management.dto.ProjectDto.Precondition;
import com.daram.admin.management.dto.ProjectDto.ProjectSummary;
import com.daram.admin.management.dto.ProjectDto.UpdateProjectRequest;
import com.daram.admin.management.repository.AuditLogRepository;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.RuntimeInstanceRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.security.totp.TotpUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ProjectAdminServiceTest {

    private static final String ADMIN_OTP_SECRET = "JBSWY3DPEHPK3PXP";
    /** 삭제 대상 테이블 (project_key 보유, V1~V6 grep 으로 확정) — 삭제 순서 고정, projects 는 마지막. */
    private static final List<String> DELETED_TABLES = List.of(
            "api_call_payloads", "api_call_records", "test_jobs", "batch_job_executions",
            "batch_trigger_commands", "batch_jobs", "runtime_instances", "secrets",
            "configuration_snapshots", "configuration_drafts", "sdk_keyless_requests", "sdk_client_keys",
            "sdk_clients", "project_members", "projects");

    @Autowired private ProjectAdminService service;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private ProjectMemberRepository memberRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private RuntimeInstanceRepository runtimeInstanceRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private AuthService authService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc mvc;
    @MockBean private Clock clock;

    private Instant t0;

    @BeforeEach
    void setUp() {
        t0 = Instant.now();
        setNow(t0);
    }

    private void setNow(Instant now) {
        when(clock.instant()).thenReturn(now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    }

    private String validOtp() {
        return String.format("%06d", TotpUtil.generateCurrentCode(ADMIN_OTP_SECRET));
    }

    private String wrongOtp() {
        return String.format("%06d", (TotpUtil.generateCurrentCode(ADMIN_OTP_SECRET) + 7) % 1_000_000);
    }

    private void createArchived(String key) {
        service.create(new CreateProjectRequest(key, "Name " + key, "desc", null), "admin");
        service.archive(key, "admin");
    }

    private long auditCount(String action, String targetId) {
        return auditLogRepository.findAll().stream()
                .filter(a -> a.getAction().equals(action) && a.getTargetId().equals(targetId)).count();
    }

    @Test
    @DisplayName("형식 위반/중복 projectKey 는 IllegalArgumentException")
    void rejectsInvalidOrDuplicateKey() {
        for (String bad : List.of("AB", "Upper-Case", "sample-service", "-leading", "has_underscore")) {
            assertThatThrownBy(() -> service.create(new CreateProjectRequest(bad, "n", null, null), "admin"))
                    .as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> service.create(new CreateProjectRequest("ok-key", " ", null, null), "admin"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("SUPER_ADMIN 은 초기 OPERATOR 로 지정할 수 없다")
    void rejectsSuperAdminAsInitialOperator() {
        Long adminId = userRepository.findByUsername("admin").orElseThrow().getId();
        assertThatThrownBy(() -> service.create(new CreateProjectRequest("p-sa", "SA", null, adminId), "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(projectRepository.existsByProjectKey("p-sa")).isFalse();
    }

    @Test
    @DisplayName("초기 OPERATOR 지정 생성 + CREATE_PROJECT 감사 로그")
    void createWithInitialOperator() {
        Long op1 = userRepository.findByUsername("operator1").orElseThrow().getId();
        ProjectSummary s = service.create(new CreateProjectRequest("p-new", "New", "d", op1), "admin");

        assertThat(s.status()).isEqualTo(ProjectStatus.ACTIVE);
        assertThat(s.memberCount()).isEqualTo(1);
        assertThat(s.permanentDeleteAvailableAt()).isNull();
        assertThat(memberRepository.findByProjectKeyAndUserId("p-new", op1).orElseThrow().getProjectRole())
                .isEqualTo(ProjectRole.OPERATOR);
        assertThat(auditCount("CREATE_PROJECT", "p-new")).isEqualTo(1);
    }

    @Test
    @DisplayName("update 는 이름/설명만 변경하고 UPDATE_PROJECT 감사")
    void updateChangesNameAndDescription() {
        service.create(new CreateProjectRequest("p-upd", "Old", "old", null), "admin");
        ProjectSummary s = service.update("p-upd", new UpdateProjectRequest("New", "new"), "admin");
        assertThat(s.name()).isEqualTo("New");
        assertThat(s.description()).isEqualTo("new");
        assertThat(auditCount("UPDATE_PROJECT", "p-upd")).isEqualTo(1);
    }

    @Test
    @DisplayName("보관/복구 시 status, archivedAt, archivedBy 가 변화한다")
    void archiveAndRestore() {
        service.create(new CreateProjectRequest("p-arc", "Arc", null, null), "admin");
        service.archive("p-arc", "admin");
        var p = projectRepository.findByProjectKey("p-arc").orElseThrow();
        assertThat(p.getStatus()).isEqualTo(ProjectStatus.ARCHIVED);
        assertThat(p.getArchivedAt()).isNotNull();
        assertThat(p.getArchivedBy()).isEqualTo("admin");
        assertThat(auditCount("ARCHIVE_PROJECT", "p-arc")).isEqualTo(1);

        service.restore("p-arc", "admin");
        p = projectRepository.findByProjectKey("p-arc").orElseThrow();
        assertThat(p.getStatus()).isEqualTo(ProjectStatus.ACTIVE);
        assertThat(p.getArchivedAt()).isNull();
        assertThat(p.getArchivedBy()).isNull();
        assertThat(auditCount("RESTORE_PROJECT", "p-arc")).isEqualTo(1);
    }

    @Test
    @DisplayName("보관 후 7일 미만이면 삭제 불가 + DELETE_PROJECT_REJECTED (롤백과 무관하게 영속)")
    void cannotDeleteBeforeSevenDays() {
        createArchived("p-early");
        setNow(t0.plus(Duration.ofDays(7)).minus(Duration.ofMinutes(1)));

        DeletionPreview preview = service.previewDeletion("p-early");
        assertThat(preview.deletable()).isFalse();
        assertThat(precondition(preview, "ARCHIVED_7_DAYS").passed()).isFalse();

        assertThatThrownBy(() -> service.deletePermanently("p-early",
                new DeleteProjectRequest("p-early", validOtp()), "admin"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(projectRepository.existsByProjectKey("p-early")).isTrue();
        assertThat(auditCount("DELETE_PROJECT_REJECTED", "p-early")).isEqualTo(1);
    }

    @Test
    @DisplayName("보관하지 않은 프로젝트는 삭제 불가")
    void cannotDeleteActiveProject() {
        service.create(new CreateProjectRequest("p-active", "Active", null, null), "admin");
        setNow(t0.plus(Duration.ofDays(30)));
        assertThatThrownBy(() -> service.deletePermanently("p-active",
                new DeleteProjectRequest("p-active", validOtp()), "admin"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(projectRepository.existsByProjectKey("p-active")).isTrue();
        assertThat(auditCount("DELETE_PROJECT_REJECTED", "p-active")).isEqualTo(1);
    }

    @Test
    @DisplayName("최근 10분 내 heartbeat 인스턴스가 있으면 삭제 불가")
    void cannotDeleteWithRecentHeartbeat() {
        createArchived("p-hb");
        Instant now = t0.plus(Duration.ofDays(7)).plus(Duration.ofMinutes(1));
        setNow(now);
        RuntimeInstanceEntity inst = runtimeInstanceRepository.saveAndFlush(RuntimeInstanceEntity.builder()
                .instanceId("inst-hb-1").projectKey("p-hb").envType(EnvironmentType.DEV)
                .lastHeartbeatAt(now.minus(Duration.ofMinutes(5))).build());

        DeletionPreview preview = service.previewDeletion("p-hb");
        assertThat(preview.deletable()).isFalse();
        assertThat(precondition(preview, "NO_ACTIVE_INSTANCES").passed()).isFalse();
        assertThat(precondition(preview, "ARCHIVED_7_DAYS").passed()).isTrue();
        assertThatThrownBy(() -> service.deletePermanently("p-hb",
                new DeleteProjectRequest("p-hb", validOtp()), "admin"))
                .isInstanceOf(IllegalStateException.class);

        // 15분 전 heartbeat 는 통과
        inst.setLastHeartbeatAt(now.minus(Duration.ofMinutes(15)));
        runtimeInstanceRepository.saveAndFlush(inst);
        assertThat(precondition(service.previewDeletion("p-hb"), "NO_ACTIVE_INSTANCES").passed()).isTrue();
    }

    @Test
    @DisplayName("RUNNING 배치 실행이 있으면 삭제 불가")
    void cannotDeleteWithRunningBatch() {
        createArchived("p-batch");
        setNow(t0.plus(Duration.ofDays(7)).plus(Duration.ofMinutes(1)));
        jdbc.update("INSERT INTO batch_job_executions (execution_id, project_key, env_type, job_key, trigger_type, triggered_by, status) "
                + "VALUES ('exec-run-1', 'p-batch', 'DEV', 'job', 'MANUAL', 'admin', 'RUNNING')");

        DeletionPreview preview = service.previewDeletion("p-batch");
        assertThat(precondition(preview, "NO_RUNNING_BATCH").passed()).isFalse();
        assertThat(preview.deletable()).isFalse();
        assertThatThrownBy(() -> service.deletePermanently("p-batch",
                new DeleteProjectRequest("p-batch", validOtp()), "admin"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("확인 키 불일치/틀린 OTP/직전 사용 OTP 재사용은 모두 거부된다")
    void rejectsWrongConfirmKeyOrOtp() {
        createArchived("p-otp");
        createArchived("p-otp2");
        setNow(t0.plus(Duration.ofDays(7)).plus(Duration.ofMinutes(1)));

        assertThatThrownBy(() -> service.deletePermanently("p-otp",
                new DeleteProjectRequest("p-ot", validOtp()), "admin"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.deletePermanently("p-otp",
                new DeleteProjectRequest("p-otp", wrongOtp()), "admin"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(projectRepository.existsByProjectKey("p-otp")).isTrue();
        assertThat(auditCount("DELETE_PROJECT_REJECTED", "p-otp")).isEqualTo(2);

        // 정상 OTP 로 한 프로젝트를 삭제하면, 같은 코드로 다른 프로젝트 삭제는 거부 (재사용 방지)
        String otp = validOtp();
        service.deletePermanently("p-otp", new DeleteProjectRequest("p-otp", otp), "admin");
        assertThatThrownBy(() -> service.deletePermanently("p-otp2",
                new DeleteProjectRequest("p-otp2", otp), "admin"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(projectRepository.existsByProjectKey("p-otp2")).isTrue();
    }

    @Test
    @DisplayName("verifyOtpForReauth: 같은 코드는 90초 이내 재사용 불가")
    void verifyOtpForReauthBlocksReuse() {
        String otp = validOtp();
        assertThat(authService.verifyOtpForReauth("admin", otp)).isTrue();
        assertThat(authService.verifyOtpForReauth("admin", otp)).isFalse();
        assertThat(authService.verifyOtpForReauth("admin", wrongOtp())).isFalse();
        assertThat(authService.verifyOtpForReauth("no-such-user", otp)).isFalse();
    }

    @Test
    @DisplayName("프로젝트의 모든 행이 삭제되고 다른 프로젝트 데이터는 보존된다")
    void deletesAllRowsOfProject() {
        Long op1 = userRepository.findByUsername("operator1").orElseThrow().getId();
        service.create(new CreateProjectRequest("p-del", "Del", null, op1), "admin");
        seed("p-del");
        service.archive("p-del", "admin");

        assertThat(service.previewDeletion("p-del").rowCounts())
                .containsEntry("sdk_clients", 1L).containsEntry("sdk_client_keys", 1L)
                .containsEntry("sdk_keyless_requests", 1L);
        Map<String, Long> sampleBefore = countsFor("sample-service");
        setNow(t0.plus(Duration.ofDays(7)).plus(Duration.ofMinutes(1)));

        Map<String, Long> counts = service.deletePermanently("p-del", new DeleteProjectRequest("p-del", validOtp()), "admin");

        assertThat(counts.keySet()).containsExactlyElementsOf(DELETED_TABLES);
        assertThat(counts).containsEntry("secrets", 1L).containsEntry("configuration_drafts", 1L)
                .containsEntry("configuration_snapshots", 1L).containsEntry("batch_jobs", 1L)
                .containsEntry("batch_job_executions", 1L).containsEntry("api_call_records", 1L)
                .containsEntry("api_call_payloads", 1L).containsEntry("project_members", 1L)
                .containsEntry("sdk_clients", 1L).containsEntry("sdk_client_keys", 1L)
                .containsEntry("sdk_keyless_requests", 1L)
                .containsEntry("projects", 1L);
        assertThat(countsFor("p-del").values()).allMatch(c -> c == 0L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM api_call_payloads WHERE record_id = 99001", Long.class)).isZero();
        assertThat(countsFor("sample-service")).isEqualTo(sampleBefore);
        assertThat(auditCount("DELETE_PROJECT", "p-del")).isEqualTo(1);
    }

    @Test
    @DisplayName("보관된 프로젝트도 SDK 스냅샷 조회는 계속 동작한다 (세션 없음)")
    void archivedProjectStillServesSdkSnapshot() throws Exception {
        // DataInitializer 가 sample-service DEV 스냅샷을 publish 해 둔 상태
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM configuration_snapshots WHERE project_key='sample-service' AND env_type='DEV'", Long.class))
                .isGreaterThan(0);
        service.archive("sample-service", "admin");

        mvc.perform(get("/api/v1/sync/snapshot").param("projectKey", "sample-service").param("envType", "DEV"))
                .andExpect(status().isOk());
    }

    private static Precondition precondition(DeletionPreview preview, String code) {
        return preview.preconditions().stream().filter(p -> p.code().equals(code)).findFirst().orElseThrow();
    }

    private void seed(String key) {
        jdbc.update("INSERT INTO configuration_drafts (project_key, env_type, status, content_json, created_by) VALUES (?, 'DEV', 'DRAFT', '{}', 'admin')", key);
        jdbc.update("INSERT INTO configuration_snapshots (snapshot_id, project_key, env_type, version, content_json, snapshot_hash, published_by) VALUES (?, ?, 'DEV', 1, '{}', 'h', 'admin')", "snap-" + key, key);
        jdbc.update("INSERT INTO secrets (ref_id, project_key, env_type, secret_key, encrypted_value, provider_type) VALUES (?, ?, 'DEV', 'K', 'enc', 'DB_ENCRYPTED')", "sec-" + key, key);
        jdbc.update("INSERT INTO batch_jobs (project_key, env_type, job_key, job_name) VALUES (?, 'DEV', 'job', 'Job')", key);
        jdbc.update("INSERT INTO batch_job_executions (execution_id, project_key, env_type, job_key, trigger_type, triggered_by, status) VALUES (?, ?, 'DEV', 'job', 'MANUAL', 'admin', 'SUCCESS')", "exec-" + key, key);
        jdbc.update("INSERT INTO api_call_records (id, correlation_id, project_key, env_type, system_id, api_id, http_method, endpoint, status_code, response_time_ms, is_success) VALUES (99001, 'c', ?, 'DEV', 's', 'a', 'GET', '/x', 200, 1, TRUE)", key);
        jdbc.update("INSERT INTO api_call_payloads (record_id, request_body) VALUES (99001, 'body')");
        jdbc.update("INSERT INTO sdk_clients (project_key, env_type, client_name, status, created_by) VALUES (?, 'DEV', 'del-svc', 'ACTIVE', 'admin')", key);
        jdbc.update("INSERT INTO sdk_client_keys (client_id, key_prefix, key_hash, status, created_by) "
                + "SELECT id, ?, 'h', 'ACTIVE', 'admin' FROM sdk_clients WHERE project_key = ?", "k" + Math.abs(key.hashCode()), key);
        jdbc.update("INSERT INTO sdk_keyless_requests (project_key, env_type, instance_id, path_group, first_seen_at, last_seen_at, hit_count) "
                + "VALUES (?, 'DEV', 'i', 'sync', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 1)", key);
    }

    private Map<String, Long> countsFor(String key) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (String t : DELETED_TABLES) {
            String sql = t.equals("api_call_payloads")
                    ? "SELECT COUNT(*) FROM api_call_payloads WHERE record_id IN (SELECT id FROM api_call_records WHERE project_key = ?)"
                    : t.equals("sdk_client_keys")
                    ? "SELECT COUNT(*) FROM sdk_client_keys WHERE client_id IN (SELECT id FROM sdk_clients WHERE project_key = ?)"
                    : "SELECT COUNT(*) FROM " + t + " WHERE project_key = ?";
            m.put(t, jdbc.queryForObject(sql, Long.class, key));
        }
        return m;
    }
}
