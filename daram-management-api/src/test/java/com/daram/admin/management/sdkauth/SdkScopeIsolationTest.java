package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.BatchCommandType;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.BatchJobEntity;
import com.daram.admin.management.domain.BatchTriggerCommandEntity;
import com.daram.admin.management.domain.ConfigurationSnapshotEntity;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.domain.RuntimeInstanceEntity;
import com.daram.admin.management.repository.BatchJobRepository;
import com.daram.admin.management.repository.BatchTriggerCommandRepository;
import com.daram.admin.management.repository.ConfigurationSnapshotRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.RuntimeInstanceRepository;
import com.daram.admin.management.secret.DbEnvelopeSecretProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 키로 인증된 SDK 요청은 키의 project/env 범위를 벗어난 데이터를 읽거나 쓸 수 없다(PERMISSIVE 모드).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "daram.sdk-auth.mode=PERMISSIVE")
class SdkScopeIsolationTest {

    private static final String PA = "pa";
    private static final String PB = "pb";
    private static final String HDR = "X-Daram-Client-Key";
    private static final String B_PLAIN = "pb-plain-secret-value";

    @Autowired private MockMvc mvc;
    @Autowired private SdkKeyService keyService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private ConfigurationSnapshotRepository snapshotRepository;
    @Autowired private RuntimeInstanceRepository instanceRepository;
    @Autowired private BatchJobRepository jobRepository;
    @Autowired private BatchTriggerCommandRepository commandRepository;
    @Autowired private DbEnvelopeSecretProvider secretProvider;

    private String kA;
    private String kB;
    private String rB;

    @BeforeEach
    void setUp() {
        projectRepository.save(ProjectEntity.builder().projectKey(PA).name("pa").status(ProjectStatus.ACTIVE)
                .createdAt(Instant.now()).build());
        projectRepository.save(ProjectEntity.builder().projectKey(PB).name("pb").status(ProjectStatus.ACTIVE)
                .createdAt(Instant.now()).build());
        kA = keyService.createClient(PA, EnvironmentType.DEV, "client-a", "tester").rawKey();
        kB = keyService.createClient(PB, EnvironmentType.DEV, "client-b", "tester").rawKey();
        rB = secretProvider.storeSecret(PB, EnvironmentType.DEV, "db-password", B_PLAIN);
        saveSnapshot(PA);
        saveSnapshot(PB);
        for (String p : new String[]{PA, PB}) {
            jobRepository.save(BatchJobEntity.builder().projectKey(p).envType(EnvironmentType.DEV)
                    .jobKey("job").jobName("job").build());
        }
    }

    @AfterEach
    void cleanKeyless() {
        // keyless 기록은 REQUIRES_NEW 로 커밋되므로 테스트 트랜잭션 롤백 대상이 아니다.
        jdbc.update("DELETE FROM sdk_keyless_requests WHERE project_key IN ('pa','pb')");
    }

    private void saveSnapshot(String project) {
        snapshotRepository.save(ConfigurationSnapshotEntity.builder()
                .snapshotId("snap-" + project + "-" + UUID.randomUUID().toString().substring(0, 8))
                .projectKey(project).envType(EnvironmentType.DEV).version(1L)
                .contentJson("{\"projectId\":\"" + project + "\"}").snapshotHash("h-" + project)
                .publishedBy("tester").build());
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
        return b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    // ---------- 쿼리 기반 ----------

    @Test
    void snapshotOtherProject403() throws Exception {
        mvc.perform(get("/api/v1/sync/snapshot?projectKey=pb&envType=DEV").header(HDR, kA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SDK_SCOPE_MISMATCH"));
        mvc.perform(get("/api/v1/sync/snapshot?projectKey=pa&envType=PROD").header(HDR, kA))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/sync/snapshot?projectKey=pa&envType=DEV").header(HDR, kA))
                .andExpect(status().isOk());
        Integer audits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'SDK_SCOPE_MISMATCH' AND operator = 'sdk:client-a'",
                Integer.class);
        assertThat(audits).isEqualTo(1); // 같은 출처는 1분 1건
        String detail = jdbc.queryForObject(
                "SELECT COALESCE(detail_json,'') FROM audit_logs WHERE action = 'SDK_SCOPE_MISMATCH'", String.class);
        assertThat(detail).doesNotContain(kA);
    }

    @Test
    void versionOtherProject403() throws Exception {
        mvc.perform(get("/api/v1/sync/version?projectKey=pb&envType=DEV").header(HDR, kA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SDK_SCOPE_MISMATCH"));
        mvc.perform(get("/api/v1/sync/version?projectKey=pa&envType=DEV").header(HDR, kA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectKey").value(PA));
    }

    @Test
    void configsOtherProject403() throws Exception {
        mvc.perform(get("/api/v1/sync/batch/configs?projectKey=pb&envType=DEV").header(HDR, kA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SDK_SCOPE_MISMATCH"));
        mvc.perform(get("/api/v1/sync/batch/configs?projectKey=pa&envType=DEV").header(HDR, kA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].projectKey").value(PA));
    }

    // ---------- secret ----------

    @Test
    void secretOtherProject404() throws Exception {
        mvc.perform(get("/api/v1/sync/secret/" + rB).header(HDR, kA))
                .andExpect(status().isNotFound())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(B_PLAIN))));
        mvc.perform(get("/api/v1/sync/secret/does-not-exist").header(HDR, kA))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/sync/secret/" + rB).header(HDR, kB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secretValue").value(B_PLAIN));
    }

    // ---------- heartbeat ----------

    @Test
    void heartbeatOtherProject403() throws Exception {
        mvc.perform(json(post("/api/v1/sync/heartbeat").header(HDR, kA),
                        "{\"instanceId\":\"inst-x\",\"projectKey\":\"pb\",\"envType\":\"DEV\",\"currentVersion\":1}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SDK_SCOPE_MISMATCH"));
        assertThat(instanceRepository.findByInstanceId("inst-x")).isEmpty();
    }

    @Test
    void heartbeatHijackOtherInstance403() throws Exception {
        Instant before = Instant.parse("2026-01-01T00:00:00Z");
        instanceRepository.saveAndFlush(RuntimeInstanceEntity.builder().instanceId("inst-b").projectKey(PB)
                .envType(EnvironmentType.DEV).ipAddress("10.0.0.2").currentSnapshotVersion(7L)
                .lastHeartbeatAt(before).build());
        mvc.perform(json(post("/api/v1/sync/heartbeat").header(HDR, kA),
                        "{\"instanceId\":\"inst-b\",\"projectKey\":\"pa\",\"envType\":\"DEV\",\"ipAddress\":\"6.6.6.6\",\"currentVersion\":99}"))
                .andExpect(status().isForbidden());
        RuntimeInstanceEntity row = instanceRepository.findByInstanceId("inst-b").orElseThrow();
        assertThat(row.getProjectKey()).isEqualTo(PB);
        assertThat(row.getIpAddress()).isEqualTo("10.0.0.2");
        assertThat(row.getCurrentSnapshotVersion()).isEqualTo(7L);
        assertThat(row.getLastHeartbeatAt()).isEqualTo(before);
    }

    @Test
    void heartbeatRecordsClientName() throws Exception {
        mvc.perform(json(post("/api/v1/sync/heartbeat").header(HDR, kA),
                        "{\"instanceId\":\"inst-a\",\"projectKey\":\"pa\",\"envType\":\"DEV\",\"currentVersion\":1}"))
                .andExpect(status().isOk());
        assertThat(instanceRepository.findByInstanceId("inst-a").orElseThrow().getClientName()).isEqualTo("client-a");
    }

    @Test
    void nullProjectFilledFromPrincipal() throws Exception {
        mvc.perform(json(post("/api/v1/sync/heartbeat").header(HDR, kA),
                        "{\"instanceId\":\"inst-null\",\"currentVersion\":1}"))
                .andExpect(status().isOk());
        RuntimeInstanceEntity row = instanceRepository.findByInstanceId("inst-null").orElseThrow();
        assertThat(row.getProjectKey()).isEqualTo(PA);
        assertThat(row.getEnvType()).isEqualTo(EnvironmentType.DEV);
    }

    // ---------- batch ----------

    @Test
    void registerOtherProject403() throws Exception {
        mvc.perform(json(post("/api/v1/sync/batch/register").header(HDR, kA),
                        "{\"instanceId\":\"i1\",\"projectKey\":\"pb\",\"envType\":\"DEV\",\"jobKeys\":[\"job\"]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SDK_SCOPE_MISMATCH"));
        assertThat(jobRepository.findByProjectKeyAndEnvTypeAndJobKey(PB, EnvironmentType.DEV, "job")
                .orElseThrow().isWorkerRegistered()).isFalse();
        mvc.perform(json(post("/api/v1/sync/batch/register").header(HDR, kA),
                        "{\"instanceId\":\"i1\",\"projectKey\":\"pa\",\"envType\":\"DEV\",\"jobKeys\":[\"job\"]}"))
                .andExpect(status().isOk());
    }

    @Test
    void claimOtherProject403() throws Exception {
        commandRepository.save(BatchTriggerCommandEntity.builder().commandId("cmd-b").projectKey(PB)
                .envType(EnvironmentType.DEV).jobKey("job").commandType(BatchCommandType.RUN)
                .requestedBy("tester").build());
        mvc.perform(json(post("/api/v1/sync/batch/commands/claim").header(HDR, kA),
                        "{\"instanceId\":\"i1\",\"projectKey\":\"pb\",\"envType\":\"DEV\",\"jobKeys\":[\"job\"]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SDK_SCOPE_MISMATCH"));
        assertThat(commandRepository.findByCommandId("cmd-b").orElseThrow().getClaimedBy()).isNull();
    }

    @Test
    void reportOtherProjectExecution403() throws Exception {
        mvc.perform(json(post("/api/v1/sync/batch/executions/report").header(HDR, kB),
                        "{\"executionId\":\"exec-b\",\"projectKey\":\"pb\",\"envType\":\"DEV\",\"jobKey\":\"job\",\"status\":\"RUNNING\",\"processedCount\":5}"))
                .andExpect(status().isOk());
        mvc.perform(json(post("/api/v1/sync/batch/executions/report").header(HDR, kA),
                        "{\"executionId\":\"exec-b\",\"projectKey\":\"pa\",\"envType\":\"DEV\",\"jobKey\":\"job\",\"status\":\"FAILED\",\"processedCount\":0,\"errorMessage\":\"hijack\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SDK_SCOPE_MISMATCH"));
        var row = jdbc.queryForMap("SELECT project_key, status, processed_count, error_message FROM batch_job_executions WHERE execution_id = 'exec-b'");
        assertThat(row.get("PROJECT_KEY")).isEqualTo(PB);
        assertThat(row.get("STATUS")).isEqualTo("RUNNING");
        assertThat(((Number) row.get("PROCESSED_COUNT")).longValue()).isEqualTo(5L);
        assertThat(row.get("ERROR_MESSAGE")).isNull();
    }

    @Test
    void reportCannotCompleteOtherProjectCommand() throws Exception {
        commandRepository.save(BatchTriggerCommandEntity.builder().commandId("cmd-b2").projectKey(PB)
                .envType(EnvironmentType.DEV).jobKey("job").commandType(BatchCommandType.RUN)
                .requestedBy("tester").build());
        mvc.perform(json(post("/api/v1/sync/batch/executions/report").header(HDR, kA),
                        "{\"executionId\":\"exec-a2\",\"commandId\":\"cmd-b2\",\"projectKey\":\"pa\",\"envType\":\"DEV\",\"jobKey\":\"job\",\"status\":\"COMPLETED\"}"))
                .andExpect(status().isForbidden());
        assertThat(commandRepository.findByCommandId("cmd-b2").orElseThrow().getStatus().name()).isEqualTo("PENDING");
    }

    @Test
    void reportRecordsClientName() throws Exception {
        mvc.perform(json(post("/api/v1/sync/batch/executions/report").header(HDR, kA),
                        "{\"executionId\":\"exec-a\",\"jobKey\":\"job\",\"status\":\"RUNNING\"}"))
                .andExpect(status().isOk());
        var row = jdbc.queryForMap("SELECT project_key, env_type, client_name FROM batch_job_executions WHERE execution_id = 'exec-a'");
        assertThat(row.get("CLIENT_NAME")).isEqualTo("client-a");
        assertThat(row.get("PROJECT_KEY")).isEqualTo(PA);
        assertThat(row.get("ENV_TYPE")).isEqualTo("DEV");
    }

    @Test
    void lockOtherPrefix403() throws Exception {
        for (String path : new String[]{"/api/v1/sync/batch/locks/acquire", "/api/v1/sync/batch/locks/release"}) {
            for (String bad : new String[]{"pb:DEV:job", "pa:PROD:job", "pa:DEVX:job", "job", "pa"}) {
                mvc.perform(json(post(path).header(HDR, kA),
                                "{\"lockKey\":\"" + bad + "\",\"instanceId\":\"i1\",\"ttlSeconds\":60}"))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("SDK_SCOPE_MISMATCH"));
            }
        }
        mvc.perform(json(post("/api/v1/sync/batch/locks/acquire").header(HDR, kA),
                        "{\"lockKey\":\"pa:DEV:job\",\"instanceId\":\"i1\",\"ttlSeconds\":60}"))
                .andExpect(status().isOk());
        mvc.perform(json(post("/api/v1/sync/batch/locks/release").header(HDR, kA),
                        "{\"lockKey\":\"pa:DEV:job\",\"instanceId\":\"i1\",\"ttlSeconds\":60}"))
                .andExpect(status().isOk());
    }

    // ---------- telemetry ----------

    private static String item(String corr, String project) {
        String p = project == null ? "null" : "\"" + project + "\"";
        String env = project == null ? "null" : "\"DEV\"";
        return "{\"correlationId\":\"" + corr + "\",\"projectKey\":" + p + ",\"envType\":" + env
                + ",\"systemId\":\"s\",\"apiId\":\"a\",\"httpMethod\":\"GET\",\"endpoint\":\"/x\","
                + "\"statusCode\":200,\"responseTimeMs\":5,\"isSuccess\":true}";
    }

    @Test
    void telemetryNullFilledMixedRejected() throws Exception {
        mvc.perform(json(post("/api/v1/telemetry/ingest").header(HDR, kA),
                        "[" + item("c-pa", PA) + "," + item("c-null", null) + "]"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForList("SELECT project_key FROM api_call_records WHERE correlation_id IN ('c-pa','c-null')",
                String.class)).containsExactly(PA, PA);
        assertThat(jdbc.queryForObject("SELECT env_type FROM api_call_records WHERE correlation_id = 'c-null'",
                String.class)).isEqualTo("DEV");

        mvc.perform(json(post("/api/v1/telemetry/ingest").header(HDR, kA),
                        "[" + item("m-pa", PA) + "," + item("m-pb", PB) + "]"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SDK_SCOPE_MISMATCH"));
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM api_call_records WHERE correlation_id IN ('m-pa','m-pb')", Integer.class))
                .isZero();
    }

    // ---------- PERMISSIVE / ARCHIVED ----------

    @Test
    void keylessStillWorksInPermissive() throws Exception {
        mvc.perform(get("/api/v1/sync/snapshot?projectKey=pa&envType=DEV")).andExpect(status().isOk());
        Integer rows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sdk_keyless_requests WHERE project_key = 'pa' AND env_type = 'DEV' AND path_group = 'snapshot'",
                Integer.class);
        assertThat(rows).isEqualTo(1);
        // keyless 는 여전히 범위 제약 없이 기존처럼 동작한다(ENFORCE 전환 전까지).
        mvc.perform(get("/api/v1/sync/secret/" + rB)).andExpect(status().isOk());
    }

    @Test
    void keylessOversizeInstanceIdDoesNotFail() throws Exception {
        String huge = "i".repeat(500);
        mvc.perform(json(post("/api/v1/sync/batch/register"),
                        "{\"instanceId\":\"" + huge + "\",\"projectKey\":\"pa\",\"envType\":\"DEV\",\"jobKeys\":[\"job\"]}"))
                .andExpect(status().isOk());
        Integer maxLen = jdbc.queryForObject(
                "SELECT COALESCE(MAX(LENGTH(instance_id)),0) FROM sdk_keyless_requests WHERE project_key = 'pa'",
                Integer.class);
        assertThat(maxLen).isLessThanOrEqualTo(128);
    }

    @Test
    void archivedProjectSdkStillWorks() throws Exception {
        ProjectEntity pa = projectRepository.findByProjectKey(PA).orElseThrow();
        pa.setStatus(ProjectStatus.ARCHIVED);
        projectRepository.saveAndFlush(pa);
        mvc.perform(get("/api/v1/sync/snapshot?projectKey=pa&envType=DEV").header(HDR, kA))
                .andExpect(status().isOk());
    }
}
