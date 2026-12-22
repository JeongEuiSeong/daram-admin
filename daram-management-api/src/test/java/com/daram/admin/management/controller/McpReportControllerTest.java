package com.daram.admin.management.controller;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.BatchTriggerType;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.AuditLogEntity;
import com.daram.admin.management.domain.BatchJobEntity;
import com.daram.admin.management.domain.BatchJobExecutionEntity;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.mcpkey.IssuedMcpKey;
import com.daram.admin.management.mcpkey.McpKeyRepository;
import com.daram.admin.management.mcpkey.McpKeyService;
import com.daram.admin.management.repository.AuditLogRepository;
import com.daram.admin.management.repository.BatchJobExecutionRepository;
import com.daram.admin.management.repository.BatchJobRepository;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.security.delegation.DelegatedAccessDeniedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MCP 조회 API. 실제 필터 체인으로 키 인증부터 응답까지 검증한다.
 * 감사 행이 실제로 커밋되는지 보려고 클래스 트랜잭션을 쓰지 않고, 전용 프로젝트를 만들어 테스트마다 지운다.
 */
@SpringBootTest
@AutoConfigureMockMvc
class McpReportControllerTest {

    private static final String T5 = "mcp-report-t5";
    private static final String FOREIGN = "mcp-report-foreign";
    private static final String P1 = "sample-service";
    private static final EnvironmentType ENV = EnvironmentType.DEV;
    private static final String SECRET_TEXT = "SuperSecret123";

    @Autowired private MockMvc mvc;
    @Autowired private McpReportController controller;
    @Autowired private McpKeyService keyService;
    @Autowired private McpKeyRepository keyRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private ProjectMemberRepository memberRepository;
    @Autowired private BatchJobRepository jobRepository;
    @Autowired private BatchJobExecutionRepository executionRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    private UserEntity viewer;
    private IssuedMcpKey key;
    private long auditBaseline;

    @BeforeEach
    void setUp() {
        viewer = userRepository.findByUsername("viewer1").orElseThrow();
        projectRepository.saveAndFlush(ProjectEntity.builder().projectKey(T5).name("보고서 테스트").build());
        projectRepository.saveAndFlush(ProjectEntity.builder().projectKey(FOREIGN).name("남의 프로젝트").build());
        memberRepository.saveAndFlush(ProjectMemberEntity.builder()
                .projectKey(T5).userId(viewer.getId()).projectRole(ProjectRole.VIEWER).grantedBy("test").build());
        key = keyService.issue(viewer.getId(), "보고서용", Set.of(T5), null, "viewer1");
        auditBaseline = auditLogRepository.findAll().stream().mapToLong(AuditLogEntity::getId).max().orElse(0);
    }

    @AfterEach
    void tearDown() {
        keyRepository.deleteAll(keyRepository.findByUserIdOrderByCreatedAtDesc(viewer.getId()));
        for (String p : List.of(T5, FOREIGN)) {
            executionRepository.deleteAll(executionRepository.findAll().stream()
                    .filter(e -> e.getProjectKey().equals(p)).toList());
            jobRepository.deleteAll(jobRepository.findAll().stream().filter(j -> j.getProjectKey().equals(p)).toList());
            memberRepository.findAll().stream().filter(m -> m.getProjectKey().equals(p))
                    .forEach(memberRepository::delete);
            projectRepository.findByProjectKey(p).ifPresent(projectRepository::delete);
        }
    }

    private MockHttpServletRequestBuilder api(String path) {
        return get("/api/v1/mcp" + path).header("Authorization", "Bearer " + key.rawKey());
    }

    private BatchJobEntity job(String jobKey) {
        return jobRepository.saveAndFlush(BatchJobEntity.builder().projectKey(T5).envType(ENV)
                .jobKey(jobKey).jobName(jobKey + " 이름").cronExpression("0 0 3 * * *").build());
    }

    private BatchJobExecutionEntity exec(String jobKey, BatchExecutionStatus status, Instant startedAt,
                                         Long durationSec, String error) {
        return executionRepository.saveAndFlush(BatchJobExecutionEntity.builder()
                .executionId(UUID.randomUUID().toString()).projectKey(T5).envType(ENV).jobKey(jobKey)
                .triggerType(BatchTriggerType.SCHEDULED).triggeredBy("scheduler").status(status)
                .paramsJson("{\"secretParam\":\"PARAMS-VALUE\"}").metricsJson("{\"수신\":\"METRICS-VALUE\"}")
                .errorMessage(error).startedAt(startedAt)
                .finishedAt(durationSec == null ? null : startedAt.plusSeconds(durationSec))
                .lastHeartbeatAt(startedAt.plusSeconds(1)).build());
    }

    private static Instant ago(Duration d) {
        return Instant.now().minus(d);
    }

    private List<AuditLogEntity> audits(String action) {
        return auditLogRepository.findAll().stream()
                .filter(a -> a.getId() > auditBaseline && a.getAction().equals(action)).toList();
    }

    private ResultActions expectError(MockHttpServletRequestBuilder b, int status, String error) throws Exception {
        return mvc.perform(b).andExpect(status().is(status))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.error").value(error))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    private static String summaryPath(String extra) {
        return "/batch-summary?projectKey=" + T5 + "&envType=DEV" + extra;
    }

    @Test
    @DisplayName("프로젝트 목록은 키 프로젝트와 현재 멤버십의 교집합이고 키 정보를 담는다")
    void projectsListIsIntersection() throws Exception {
        memberRepository.saveAndFlush(ProjectMemberEntity.builder()
                .projectKey(FOREIGN).userId(viewer.getId()).projectRole(ProjectRole.VIEWER).grantedBy("test").build());
        IssuedMcpKey both = keyService.issue(viewer.getId(), "둘 다", Set.of(T5, FOREIGN), null, "viewer1");
        job("daily-sync");
        // 멤버십을 빼면 키에 적혀 있어도 목록에서 사라진다.
        memberRepository.delete(memberRepository.findByProjectKeyAndUserId(FOREIGN, viewer.getId()).orElseThrow());
        memberRepository.flush();

        mvc.perform(get("/api/v1/mcp/projects").header("Authorization", "Bearer " + both.rawKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key.prefix").value(both.prefix()))
                .andExpect(jsonPath("$.key.expiresAt").isNotEmpty())
                .andExpect(jsonPath("$.key.daysUntilExpiry").value(org.hamcrest.Matchers.greaterThanOrEqualTo(29)))
                .andExpect(jsonPath("$.projects", hasSize(1)))
                .andExpect(jsonPath("$.projects[0].projectKey").value(T5))
                .andExpect(jsonPath("$.projects[0].name").value("보고서 테스트"))
                .andExpect(jsonPath("$.projects[0].envTypes[0]").value("DEV"))
                .andExpect(jsonPath("$.projects[0].envTypes", hasSize(1)))
                .andExpect(content().string(not(containsString(both.rawKey()))));
    }

    @Test
    @DisplayName("실행 5건이면 건수와 소요 시간의 중앙값/최대값이 맞다")
    void summaryCountsAndMedian() throws Exception {
        job("daily-sync");
        exec("daily-sync", BatchExecutionStatus.COMPLETED, ago(Duration.ofHours(10)), 10L, null);
        exec("daily-sync", BatchExecutionStatus.COMPLETED, ago(Duration.ofHours(9)), 20L, null);
        exec("daily-sync", BatchExecutionStatus.COMPLETED, ago(Duration.ofHours(8)), 60L, null);
        exec("daily-sync", BatchExecutionStatus.FAILED, ago(Duration.ofHours(7)), 30L, "연결 시간 초과");
        exec("daily-sync", BatchExecutionStatus.RUNNING, ago(Duration.ofMinutes(5)), null, null);

        mvc.perform(api(summaryPath("")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectKey").value(T5))
                .andExpect(jsonPath("$.envType").value("DEV"))
                .andExpect(jsonPath("$.jobs", hasSize(1)))
                .andExpect(jsonPath("$.jobs[0].jobKey").value("daily-sync"))
                .andExpect(jsonPath("$.jobs[0].jobName").value("daily-sync 이름"))
                .andExpect(jsonPath("$.jobs[0].cron").value("0 0 3 * * *"))
                .andExpect(jsonPath("$.jobs[0].runs").value(5))
                .andExpect(jsonPath("$.jobs[0].completed").value(3))
                .andExpect(jsonPath("$.jobs[0].failed").value(1))
                .andExpect(jsonPath("$.jobs[0].running").value(1))
                .andExpect(jsonPath("$.jobs[0].lastStatus").value("RUNNING"))
                .andExpect(jsonPath("$.jobs[0].lastError").value("연결 시간 초과"))
                // 끝난 실행(10, 20, 30, 60초)만 쓴다: 중앙값 25, 최대 60.
                .andExpect(jsonPath("$.jobs[0].durationMedianSec").value(25.0))
                .andExpect(jsonPath("$.jobs[0].durationMaxSec").value(60))
                .andExpect(jsonPath("$.jobs[0].runningSinceSec").value(org.hamcrest.Matchers.greaterThanOrEqualTo(290)))
                .andExpect(jsonPath("$.jobs[0].lastHeartbeatAt").isNotEmpty());
    }

    @Test
    @DisplayName("기간 안에 실행이 없는 잡도 0으로 나온다")
    void jobWithoutRunsAppearsWithZeros() throws Exception {
        job("idle-job");
        mvc.perform(api(summaryPath("")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobs", hasSize(1)))
                .andExpect(jsonPath("$.jobs[0].jobKey").value("idle-job"))
                .andExpect(jsonPath("$.jobs[0].runs").value(0))
                .andExpect(jsonPath("$.jobs[0].completed").value(0))
                .andExpect(jsonPath("$.jobs[0].failed").value(0))
                .andExpect(jsonPath("$.jobs[0].running").value(0))
                .andExpect(jsonPath("$.jobs[0].lastStatus").doesNotExist())
                .andExpect(jsonPath("$.jobs[0].durationMedianSec").doesNotExist())
                .andExpect(jsonPath("$.jobs[0].runningSinceSec").doesNotExist());
    }

    @Test
    @DisplayName("기간 이전에 시작해 아직 RUNNING인 실행도 요약에 보인다")
    void runningStartedBeforeWindowStillShows() throws Exception {
        job("stuck-job");
        exec("stuck-job", BatchExecutionStatus.RUNNING, ago(Duration.ofDays(2)), null, null);

        mvc.perform(api(summaryPath("")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobs[0].runs").value(0))
                .andExpect(jsonPath("$.jobs[0].running").value(1))
                .andExpect(jsonPath("$.jobs[0].runningSinceSec")
                        .value(org.hamcrest.Matchers.greaterThanOrEqualTo(2 * 86400 - 5)))
                .andExpect(jsonPath("$.jobs[0].lastHeartbeatAt").isNotEmpty())
                .andExpect(jsonPath("$.jobs[0].lastStatus").value("RUNNING"))
                .andExpect(jsonPath("$.jobs[0].lastStartedAt").isNotEmpty());
    }

    @Test
    @DisplayName("마지막 실행 정보는 기간 밖이어도 잡의 가장 최근 실행에서 온다")
    void lastExecutionComesFromOutsideWindow() throws Exception {
        job("weekly-job");
        exec("weekly-job", BatchExecutionStatus.COMPLETED, ago(Duration.ofDays(3)), 42L, null);
        exec("weekly-job", BatchExecutionStatus.FAILED, ago(Duration.ofDays(4)), 5L, "오래된 오류");

        mvc.perform(api(summaryPath("")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobs[0].runs").value(0))
                .andExpect(jsonPath("$.jobs[0].lastStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.jobs[0].lastStartedAt").isNotEmpty())
                .andExpect(jsonPath("$.jobs[0].lastFinishedAt").isNotEmpty())
                .andExpect(jsonPath("$.jobs[0].lastError").doesNotExist())
                .andExpect(jsonPath("$.jobs[0].durationMaxSec").doesNotExist());
    }

    @Test
    @DisplayName("키 밖 프로젝트는 403이고 거부 감사가 1분에 1건 남으며 원문 키는 없다")
    void foreignProjectIs403() throws Exception {
        job("daily-sync");
        for (int i = 0; i < 3; i++) {
            expectError(api("/batch-summary?projectKey=" + FOREIGN + "&envType=DEV"), 403, "PROJECT_NOT_ACCESSIBLE");
        }
        expectError(api("/batch-executions?projectKey=" + FOREIGN + "&envType=DEV"), 403, "PROJECT_NOT_ACCESSIBLE");

        assertThat(audits("MCP_KEY_ACCESS_DENIED")).singleElement().satisfies(a -> {
            assertThat(a.getOperator()).isEqualTo("viewer1 (MCP 키 dmk_" + key.prefix() + ")");
            assertThat(a.getTargetId()).isEqualTo(String.valueOf(key.id()));
            assertThat(a.getDetailJson()).contains("PROJECT_NOT_ACCESSIBLE").contains(FOREIGN)
                    .doesNotContain(key.rawKey());
            assertThat(a.getStatusCode()).isEqualTo(403);
            assertThat(a.getEndpoint()).startsWith("/api/v1/mcp/batch-summary");
        });
    }

    @Test
    @DisplayName("키 프로젝트 안이어도 멤버십이 사라지면 403")
    void membershipRemovedIs403() throws Exception {
        job("daily-sync");
        memberRepository.delete(memberRepository.findByProjectKeyAndUserId(T5, viewer.getId()).orElseThrow());
        memberRepository.flush();
        expectError(api(summaryPath("")), 403, "PROJECT_NOT_ACCESSIBLE");
    }

    @Test
    @DisplayName("인증된 주체가 요청에 없으면 세션이 있어도 401")
    void missingPrincipalIs401() {
        assertThatThrownBy(() -> controller.projects(new MockHttpServletRequest()))
                .isInstanceOfSatisfying(DelegatedAccessDeniedException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(401);
                    assertThat(e.getCode()).isEqualTo("MCP_KEY_INVALID");
                });
    }

    @Test
    @DisplayName("limit=2에 실제 3건이면 2건과 truncated=true, 최신순이며 limit=500은 400")
    void executionsLimitAndTruncated() throws Exception {
        job("daily-sync");
        exec("daily-sync", BatchExecutionStatus.COMPLETED, ago(Duration.ofHours(3)), 10L, null);
        BatchJobExecutionEntity newest = exec("daily-sync", BatchExecutionStatus.COMPLETED, ago(Duration.ofHours(1)), 10L, null);
        exec("daily-sync", BatchExecutionStatus.COMPLETED, ago(Duration.ofHours(2)), 10L, null);

        mvc.perform(api("/batch-executions?projectKey=" + T5 + "&envType=DEV&limit=2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.truncated").value(true))
                .andExpect(jsonPath("$.items[0].executionId").value(newest.getExecutionId()))
                .andExpect(jsonPath("$.items[0].jobKey").value("daily-sync"))
                .andExpect(jsonPath("$.items[0].status").value("COMPLETED"))
                .andExpect(jsonPath("$.items[0].triggerType").value("SCHEDULED"))
                .andExpect(jsonPath("$.items[0].triggeredBy").value("scheduler"));
        mvc.perform(api("/batch-executions?projectKey=" + T5 + "&envType=DEV&limit=3"))
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.truncated").value(false));
        expectError(api("/batch-executions?projectKey=" + T5 + "&envType=DEV&limit=500"), 400, "INVALID_PARAMETER")
                .andExpect(jsonPath("$.message").value(containsString("limit")));
    }

    @Test
    @DisplayName("status와 jobKey로 거르고 기간 밖 실행은 뺀다")
    void executionsFilters() throws Exception {
        job("a-job");
        job("b-job");
        exec("a-job", BatchExecutionStatus.FAILED, ago(Duration.ofHours(2)), 3L, "실패");
        exec("a-job", BatchExecutionStatus.COMPLETED, ago(Duration.ofHours(3)), 3L, null);
        exec("b-job", BatchExecutionStatus.FAILED, ago(Duration.ofHours(4)), 3L, "실패");
        exec("a-job", BatchExecutionStatus.FAILED, ago(Duration.ofDays(3)), 3L, "기간 밖");

        mvc.perform(api("/batch-executions?projectKey=" + T5 + "&envType=DEV&status=FAILED&jobKey=a-job"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].error").value("실패"));
        mvc.perform(api("/batch-executions?projectKey=" + T5 + "&envType=DEV&status=failed"))
                .andExpect(jsonPath("$.items", hasSize(2)));
    }

    @Test
    @DisplayName("오류 메시지는 먼저 가린 뒤 500자로 자르므로 비밀 일부도 남지 않는다")
    void errorMessageMaskedBeforeTruncation() throws Exception {
        job("daily-sync");
        String error = "x".repeat(480) + " password=" + SECRET_TEXT + " " + "y".repeat(1500);
        exec("daily-sync", BatchExecutionStatus.FAILED, ago(Duration.ofHours(1)), 3L, error);

        String executions = mvc.perform(api("/batch-executions?projectKey=" + T5 + "&envType=DEV"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String summary = mvc.perform(api(summaryPath(""))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        for (String body : List.of(executions, summary)) {
            assertThat(body).doesNotContain("Super", "Secret", SECRET_TEXT);
        }
        mvc.perform(api("/batch-executions?projectKey=" + T5 + "&envType=DEV"))
                .andExpect(jsonPath("$.items[0].error").value(org.hamcrest.Matchers.hasLength(
                        org.hamcrest.Matchers.lessThanOrEqualTo(500))))
                .andExpect(jsonPath("$.items[0].error").value(containsString("password=")));
        mvc.perform(api(summaryPath("")))
                .andExpect(jsonPath("$.jobs[0].lastError").value(org.hamcrest.Matchers.hasLength(
                        org.hamcrest.Matchers.lessThanOrEqualTo(500))));
    }

    @Test
    @DisplayName("현실적인 비밀 표기는 일부도 남기지 않고 가리며 일반 문장은 그대로다")
    void otherSecretShapesAreMasked() throws Exception {
        job("daily-sync");
        List<String> secretErrors = List.of(
                "token=AbCdEf123456 api_key: \"K-9988\" pwd='p w' 끝",
                "연결 실패 postgres://root:SECRETVAL@db:5432/app 끝",
                "연결 실패 postgres://root:SECRETVAL@db.example.com/app 끝",
                "{'password': 'SECa SECb'} 끝",
                "{\\\"password\\\":\\\"SECRETVAL\\\"} 끝",
                "password=\"SECa \\\" SECb\" 끝",
                "{\"password\":\"SEC\\\"TAIL\"} 끝",
                "accessKey=SECRETVAL access_key: SECRETVAL private_key=SECRETVAL serviceKey=SECRETVAL 끝",
                "<password>SECRETVAL</password> 끝",
                "run --password SECRETVAL 끝",
                "끝 authorization: ApiKey SECRETVAL",
                "끝 Authorization: Digest username=\"u\", response=\"SECRETVAL\"",
                "끝 Authorization: Bearer eyJhbGciOi.payload.sig");
        for (int i = 0; i < secretErrors.size(); i++) {
            exec("daily-sync", BatchExecutionStatus.FAILED, ago(Duration.ofMinutes(10 + i)), 3L, secretErrors.get(i));
        }
        exec("daily-sync", BatchExecutionStatus.FAILED, ago(Duration.ofMinutes(1)), 3L,
                "Connection refused: db:5432 after 3 retries; step monkey=banana failed");

        String body = mvc.perform(api("/batch-executions?projectKey=" + T5 + "&envType=DEV&limit=200"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("AbCdEf123456", "K-9988", "p w", "SECRETVAL", "SECa", "SECb", "SEC\\",
                "TAIL", "eyJhbGciOi", "payload");
        assertThat(body).contains("끝", "Connection refused: db:5432 after 3 retries; step monkey=banana failed");
    }

    @Test
    @DisplayName("params, metrics 원문은 응답에 없다")
    void noRawParamsOrMetrics() throws Exception {
        job("daily-sync");
        exec("daily-sync", BatchExecutionStatus.COMPLETED, ago(Duration.ofHours(1)), 3L, null);
        for (String path : List.of(summaryPath(""), "/batch-executions?projectKey=" + T5 + "&envType=DEV")) {
            String body = mvc.perform(api(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain("PARAMS-VALUE", "METRICS-VALUE", "paramsJson", "metricsJson",
                    "secretParam", "instanceId");
        }
    }

    @Test
    @DisplayName("잘못된 기간과 값은 500이 아니라 이름이 든 400")
    void invalidWindowsAre400() throws Exception {
        job("daily-sync");
        Instant now = Instant.now();
        String[] bad = {
                "&from=" + now + "&to=" + now.minus(Duration.ofHours(1)),
                "&from=" + now.minus(Duration.ofDays(8)) + "&to=" + now,
                "&to=" + now.plus(Duration.ofHours(1)),
                "&from=abc",
                "&to=2026-13-45T00:00:00Z",
                "&to=-1000000000-01-01T00:00:00Z",
                "&from=-1000000000-01-01T00:00:00Z",
                "&from=1999-12-31T00:00:00Z&to=2000-01-02T00:00:00Z",
        };
        for (String extra : bad) {
            expectError(api(summaryPath(extra)), 400, "INVALID_PARAMETER");
            expectError(api("/batch-executions?projectKey=" + T5 + "&envType=DEV" + extra), 400, "INVALID_PARAMETER");
        }
        expectError(api(summaryPath("&from=abc")), 400, "INVALID_PARAMETER")
                .andExpect(jsonPath("$.message").value(containsString("from")));
        expectError(api(summaryPath("&to=abc")), 400, "INVALID_PARAMETER")
                .andExpect(jsonPath("$.message").value(containsString("to")));
    }

    @Test
    @DisplayName("제어 문자나 너무 긴 projectKey/jobKey는 질의 전에 400")
    void controlCharactersAndLongKeysAre400() throws Exception {
        job("daily-sync");
        String auth = "Bearer " + key.rawKey();
        for (String bad : List.of("%00", "a%00b", "a%0Ab", "%7F", "x".repeat(129))) {
            mvc.perform(get(java.net.URI.create("/api/v1/mcp/batch-summary?projectKey=" + T5 + bad + "&envType=DEV"))
                            .header("Authorization", auth))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("INVALID_PARAMETER"))
                    .andExpect(jsonPath("$.message").value(containsString("projectKey")));
            mvc.perform(get(java.net.URI.create("/api/v1/mcp/batch-executions?projectKey=" + T5
                            + "&envType=DEV&jobKey=daily" + bad)).header("Authorization", auth))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("INVALID_PARAMETER"))
                    .andExpect(jsonPath("$.message").value(containsString("jobKey")));
        }
        expectError(api("/batch-executions?projectKey=" + "x".repeat(129) + "&envType=DEV"), 400, "INVALID_PARAMETER");
        assertThat(audits("MCP_KEY_ACCESS_DENIED")).isEmpty();
    }

    @Test
    @DisplayName("필수 파라미터 누락, 잘못된 envType/status/limit은 400이며 파라미터 이름이 메시지에 있다")
    void invalidParametersAre400() throws Exception {
        expectError(api("/batch-summary?envType=DEV"), 400, "INVALID_PARAMETER")
                .andExpect(jsonPath("$.message").value(containsString("projectKey")));
        expectError(api("/batch-summary?projectKey=" + T5), 400, "INVALID_PARAMETER")
                .andExpect(jsonPath("$.message").value(containsString("envType")));
        expectError(api("/batch-summary?projectKey=" + T5 + "&envType=STAGING"), 400, "INVALID_PARAMETER")
                .andExpect(jsonPath("$.message").value(containsString("envType")));
        expectError(api("/batch-executions?projectKey=" + T5 + "&envType=DEV&status=NOPE"), 400, "INVALID_PARAMETER")
                .andExpect(jsonPath("$.message").value(containsString("status")));
        for (String limit : List.of("abc", "0", "-1", "201")) {
            expectError(api("/batch-executions?projectKey=" + T5 + "&envType=DEV&limit=" + limit), 400,
                    "INVALID_PARAMETER").andExpect(jsonPath("$.message").value(containsString("limit")));
        }
        expectError(api("/batch-executions?projectKey=" + T5), 400, "INVALID_PARAMETER");
    }

    @Test
    @DisplayName("기본 기간은 최근 24시간이고 오프셋 시각도 받는다")
    void defaultWindowIsLast24h() throws Exception {
        job("daily-sync");
        exec("daily-sync", BatchExecutionStatus.COMPLETED, ago(Duration.ofHours(23)), 3L, null);
        exec("daily-sync", BatchExecutionStatus.COMPLETED, ago(Duration.ofHours(25)), 3L, null);

        String body = mvc.perform(api(summaryPath(""))).andExpect(status().isOk())
                .andExpect(jsonPath("$.jobs[0].runs").value(1)).andReturn().getResponse().getContentAsString();
        Instant from = Instant.parse(com.jayway.jsonpath.JsonPath.read(body, "$.from"));
        Instant to = Instant.parse(com.jayway.jsonpath.JsonPath.read(body, "$.to"));
        assertThat(Duration.between(from, to)).isEqualTo(Duration.ofHours(24));
        assertThat(Duration.between(to, Instant.now())).isLessThan(Duration.ofSeconds(30));

        // 같은 순간을 +09:00 오프셋으로 적어도 같은 결과다.
        String offsetFrom = ago(Duration.ofHours(26)).atOffset(java.time.ZoneOffset.ofHours(9)).toString();
        mvc.perform(api(summaryPath("")).param("from", offsetFrom))
                .andExpect(status().isOk()).andExpect(jsonPath("$.jobs[0].runs").value(2));
    }

    @Test
    @DisplayName("끝 시각 이후에 시작한 실행은 기간에 들지 않는다")
    void windowEndIsExclusive() throws Exception {
        job("daily-sync");
        Instant start = ago(Duration.ofHours(5)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        exec("daily-sync", BatchExecutionStatus.COMPLETED, start, 3L, null);
        mvc.perform(api(summaryPath("")).param("from", start.minusSeconds(60).toString()).param("to", start.toString()))
                .andExpect(jsonPath("$.jobs[0].runs").value(0));
        mvc.perform(api(summaryPath("")).param("from", start.toString()).param("to", start.plusSeconds(1).toString()))
                .andExpect(jsonPath("$.jobs[0].runs").value(1));
    }
}
