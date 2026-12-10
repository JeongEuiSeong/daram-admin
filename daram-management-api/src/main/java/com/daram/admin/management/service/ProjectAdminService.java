package com.daram.admin.management.service;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.dto.ProjectDto.CreateProjectRequest;
import com.daram.admin.management.dto.ProjectDto.DeleteProjectRequest;
import com.daram.admin.management.dto.ProjectDto.DeletionPreview;
import com.daram.admin.management.dto.ProjectDto.Precondition;
import com.daram.admin.management.dto.ProjectDto.ProjectSummary;
import com.daram.admin.management.dto.ProjectDto.UpdateProjectRequest;
import com.daram.admin.management.repository.BatchJobExecutionRepository;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.RuntimeInstanceRepository;
import com.daram.admin.management.repository.UserRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 프로젝트 관리(최고관리자): 생성/수정/보관/복구와 2단계 영구 삭제.
 * 영구 삭제는 보관 후 7일, 최근 10분 내 heartbeat 인스턴스 없음, RUNNING 배치 없음, 확인 키·OTP 일치를
 * 서버에서 매번 재검사하고, 단일 트랜잭션으로 프로젝트 소유 데이터를 모두 지운다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectAdminService {

    public static final Pattern PROJECT_KEY_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{2,63}$");
    public static final Duration DELETE_WAIT = Duration.ofDays(7);
    public static final int MAX_REAUTH_OTP_FAILURES = 5;
    public static final Duration HEARTBEAT_WINDOW = Duration.ofMinutes(10);

    /**
     * 영구 삭제 대상 테이블과 SQL (실행 순서 = 의존 자식 → 부모, projects 마지막).
     * V1~V6 마이그레이션에서 project_key 컬럼을 가진 테이블만 포함한다.
     * 제외: batch_distributed_locks(project_key 없음, TTL 만료), outbox_events(project_key 없음),
     * audit_logs(감사 증적은 보존), users/menus 등 프로젝트 비소유 테이블.
     * api_call_payloads 는 project_key 가 없어 api_call_records id 로 연쇄 삭제한다(records 보다 먼저).
     */
    static final Map<String, String> DELETE_STATEMENTS = buildDeleteStatements();

    private static Map<String, String> buildDeleteStatements() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("api_call_payloads", "DELETE FROM api_call_payloads WHERE record_id IN (SELECT id FROM api_call_records WHERE project_key = ?)");
        for (String t : List.of("api_call_records", "test_jobs", "batch_job_executions", "batch_trigger_commands",
                "batch_jobs", "runtime_instances", "secrets", "configuration_snapshots", "configuration_drafts")) {
            m.put(t, "DELETE FROM " + t + " WHERE project_key = ?");
        }
        // SDK 인증 테이블: 키 → 클라이언트 순(자식 먼저). FK ON DELETE CASCADE 가 있어도 미리보기 건수와 명시적 순서를 위해 직접 지운다.
        m.put("sdk_keyless_requests", "DELETE FROM sdk_keyless_requests WHERE project_key = ?");
        m.put("sdk_client_keys", "DELETE FROM sdk_client_keys WHERE client_id IN (SELECT id FROM sdk_clients WHERE project_key = ?)");
        m.put("sdk_clients", "DELETE FROM sdk_clients WHERE project_key = ?");
        for (String t : List.of("project_members", "projects")) {
            m.put(t, "DELETE FROM " + t + " WHERE project_key = ?");
        }
        return m;
    }

    private static final Map<String, String> COUNT_STATEMENTS = buildCountStatements();

    private static Map<String, String> buildCountStatements() {
        Map<String, String> m = new LinkedHashMap<>();
        DELETE_STATEMENTS.forEach((table, delete) -> m.put(table, delete.replaceFirst("^DELETE FROM", "SELECT COUNT(*) FROM")));
        return m;
    }

    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository memberRepository;
    private final UserRepository userRepository;
    private final RuntimeInstanceRepository runtimeInstanceRepository;
    private final BatchJobExecutionRepository batchJobExecutionRepository;
    private final AuditLogService auditLogService;
    private final AuthService authService;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @PersistenceContext
    private EntityManager entityManager;

    @Transactional(readOnly = true)
    public List<ProjectSummary> list() {
        return projectRepository.findAll().stream().map(this::toSummary).toList();
    }

    @Transactional
    public ProjectSummary create(CreateProjectRequest request, String actor) {
        String key = request.projectKey();
        if (key == null || !PROJECT_KEY_PATTERN.matcher(key).matches()) {
            throw new IllegalArgumentException("projectKey 형식이 올바르지 않습니다. (소문자/숫자/하이픈, 3~64자, 영숫자로 시작)");
        }
        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("프로젝트 이름은 필수입니다.");
        }
        if (projectRepository.existsByProjectKey(key)) {
            throw new IllegalArgumentException("이미 존재하는 projectKey 입니다: " + key);
        }
        if (request.initialOperatorUserId() != null) {
            var operator = userRepository.findById(request.initialOperatorUserId())
                    .orElseThrow(() -> new IllegalArgumentException("초기 OPERATOR 사용자를 찾을 수 없습니다."));
            if (operator.getRole() == com.daram.admin.common.enums.RoleType.SUPER_ADMIN) {
                throw new IllegalArgumentException("SUPER_ADMIN 계정은 프로젝트 멤버로 지정할 수 없습니다.");
            }
        }

        ProjectEntity saved = projectRepository.save(ProjectEntity.builder()
                .projectKey(key).name(request.name().trim()).description(request.description())
                .createdAt(Instant.now(clock)).build());
        if (request.initialOperatorUserId() != null) {
            memberRepository.save(ProjectMemberEntity.builder()
                    .projectKey(key).userId(request.initialOperatorUserId())
                    .projectRole(ProjectRole.OPERATOR).grantedBy(actor).build());
        }
        auditLogService.log("CREATE_PROJECT", "Project", key, actor, "Created project '" + saved.getName() + "'");
        return toSummary(saved);
    }

    @Transactional
    public ProjectSummary update(String key, UpdateProjectRequest request, String actor) {
        ProjectEntity project = find(key);
        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("프로젝트 이름은 필수입니다.");
        }
        project.setName(request.name().trim());
        project.setDescription(request.description());
        projectRepository.save(project);
        auditLogService.log("UPDATE_PROJECT", "Project", key, actor, "Updated project name/description");
        return toSummary(project);
    }

    @Transactional
    public void archive(String key, String actor) {
        ProjectEntity project = find(key);
        if (project.getStatus() == ProjectStatus.ARCHIVED) {
            throw new IllegalStateException("이미 보관된 프로젝트입니다.");
        }
        project.setStatus(ProjectStatus.ARCHIVED);
        project.setArchivedAt(Instant.now(clock));
        project.setArchivedBy(actor);
        projectRepository.save(project);
        auditLogService.log("ARCHIVE_PROJECT", "Project", key, actor, "Archived project");
    }

    @Transactional
    public void restore(String key, String actor) {
        ProjectEntity project = find(key);
        if (project.getStatus() != ProjectStatus.ARCHIVED) {
            throw new IllegalStateException("보관 상태가 아닌 프로젝트입니다.");
        }
        project.setStatus(ProjectStatus.ACTIVE);
        project.setArchivedAt(null);
        project.setArchivedBy(null);
        projectRepository.save(project);
        auditLogService.log("RESTORE_PROJECT", "Project", key, actor, "Restored project");
    }

    @Transactional(readOnly = true)
    public DeletionPreview previewDeletion(String key) {
        ProjectEntity project = find(key);
        List<Precondition> preconditions = evaluatePreconditions(project);
        Map<String, Long> counts = new LinkedHashMap<>();
        COUNT_STATEMENTS.forEach((table, sql) -> counts.put(table, jdbc.queryForObject(sql, Long.class, key)));
        return new DeletionPreview(key, preconditions.stream().allMatch(Precondition::passed), preconditions, counts);
    }

    /**
     * 영구 삭제. 확인 키 → 전제 조건 → OTP 순으로 서버에서 재검사하며, 하나라도 실패하면 아무것도 지우지 않고
     * DELETE_PROJECT_REJECTED 를 별도 트랜잭션(REQUIRES_NEW)으로 남긴 뒤 IllegalStateException 을 던진다.
     * OTP 는 마지막에 검사해 다른 조건 실패로 코드가 소모되지 않게 한다.
     */
    @Transactional
    public Map<String, Long> deletePermanently(String key, DeleteProjectRequest request, String actorUsername) {
        // 행 잠금: 동시 restore 가 ARCHIVED 검사와 삭제 사이에 끼어들지 못하게 한다.
        ProjectEntity project = projectRepository.findByProjectKeyForUpdate(key)
                .orElseThrow(() -> new IllegalArgumentException("프로젝트를 찾을 수 없습니다: " + key));

        if (request == null || !key.equals(request.confirmProjectKey())) {
            throw reject(key, actorUsername, "확인용 projectKey 가 일치하지 않습니다.");
        }
        List<Precondition> failed = evaluatePreconditions(project).stream().filter(p -> !p.passed()).toList();
        if (!failed.isEmpty()) {
            throw reject(key, actorUsername, "삭제 조건 미충족: "
                    + String.join(", ", failed.stream().map(Precondition::code).toList()));
        }
        if (!authService.verifyOtpForReauth(actorUsername, request.otpCode())) {
            String reason = "OTP 가 올바르지 않거나 이미 사용된 코드입니다.";
            reject(key, actorUsername, reason);
            throw new ReauthOtpException(reason);
        }

        // JPA 영속성 컨텍스트의 미반영 변경을 DB 에 내린 뒤 JDBC 로 일괄 삭제 (같은 트랜잭션)
        entityManager.flush();
        Map<String, Long> counts = new LinkedHashMap<>();
        DELETE_STATEMENTS.forEach((table, sql) -> counts.put(table, (long) jdbc.update(sql, key)));
        entityManager.clear();

        auditLogService.log("DELETE_PROJECT", "Project", key, actorUsername, toJson(counts));
        return counts;
    }

    private List<Precondition> evaluatePreconditions(ProjectEntity project) {
        Instant now = Instant.now(clock);

        boolean archived = project.getStatus() == ProjectStatus.ARCHIVED && project.getArchivedAt() != null;
        Instant availableAt = archived ? project.getArchivedAt().plus(DELETE_WAIT) : null;
        boolean waited = archived && !now.isBefore(availableAt);

        boolean noActiveInstances = !runtimeInstanceRepository
                .existsByProjectKeyAndLastHeartbeatAtAfter(project.getProjectKey(), now.minus(HEARTBEAT_WINDOW));
        boolean noRunningBatch = !batchJobExecutionRepository
                .existsByProjectKeyAndStatus(project.getProjectKey(), BatchExecutionStatus.RUNNING);

        return List.of(
                new Precondition("ARCHIVED_7_DAYS", waited, !archived
                        ? "보관(ARCHIVED) 상태가 아닙니다."
                        : waited ? "보관 후 7일이 경과했습니다." : "보관 후 7일 경과 필요 (가능 시각: " + availableAt + ")"),
                new Precondition("NO_ACTIVE_INSTANCES", noActiveInstances, noActiveInstances
                        ? "최근 10분 내 heartbeat 인스턴스가 없습니다."
                        : "최근 10분 내 heartbeat 를 보낸 인스턴스가 있습니다. SDK 를 중지하세요."),
                new Precondition("NO_RUNNING_BATCH", noRunningBatch, noRunningBatch
                        ? "실행 중인 배치가 없습니다."
                        : "RUNNING 상태의 배치 실행이 있습니다."));
    }

    /** 거부 감사 로그는 롤백과 무관하게 남도록 별도 트랜잭션으로 기록한다. */
    private IllegalStateException reject(String key, String actor, String reason) {
        try {
            auditLogService.logIsolated("DELETE_PROJECT_REJECTED", "Project", key, actor,
                    toJson(Map.of("reason", reason)));
        } catch (RuntimeException e) {
            log.error("[감사 로그 실패] DELETE_PROJECT_REJECTED 기록 실패: {}", key, e);
        }
        return new IllegalStateException(reason);
    }

    private ProjectEntity find(String key) {
        return projectRepository.findByProjectKey(key)
                .orElseThrow(() -> new IllegalArgumentException("프로젝트를 찾을 수 없습니다: " + key));
    }

    private ProjectSummary toSummary(ProjectEntity p) {
        Instant availableAt = p.getStatus() == ProjectStatus.ARCHIVED && p.getArchivedAt() != null
                ? p.getArchivedAt().plus(DELETE_WAIT) : null;
        return new ProjectSummary(p.getProjectKey(), p.getName(), p.getDescription(), p.getStatus(),
                p.getCreatedAt(), p.getArchivedAt(), p.getArchivedBy(),
                memberRepository.countByProjectKey(p.getProjectKey()), availableAt);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return String.valueOf(value);
        }
    }
}
