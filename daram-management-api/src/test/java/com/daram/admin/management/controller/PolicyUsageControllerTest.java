package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.ConfigurationSnapshotEntity;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.RuntimeInstanceEntity;
import com.daram.admin.management.repository.ConfigurationSnapshotRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.RuntimeInstanceRepository;
import com.daram.admin.management.support.SessionFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
class PolicyUsageControllerTest {

    private static final String P = "sample-service";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private SessionFixtures fixtures;
    @Autowired
    private RuntimeInstanceRepository instances;
    @Autowired
    private ConfigurationSnapshotRepository snapshots;
    @Autowired
    private ProjectRepository projects;

    private void instance(String client, EnvironmentType env, String declared, String fallback, Duration age) {
        instances.saveAndFlush(RuntimeInstanceEntity.builder().instanceId("i-" + UUID.randomUUID())
                .projectKey(P).envType(env).clientName(client)
                .declaredPolicyKeysJson(declared).fallbackPolicyKeysJson(fallback)
                .lastHeartbeatAt(Instant.now().minus(age)).build());
    }

    private void instance(String client, String declared, String fallback) {
        instance(client, EnvironmentType.DEV, declared, fallback, Duration.ofSeconds(10));
    }

    private void snapshot(String contentJson) {
        snapshots.saveAndFlush(ConfigurationSnapshotEntity.builder().snapshotId("s-" + UUID.randomUUID())
                .projectKey(P).envType(EnvironmentType.DEV).version(7L).contentJson(contentJson)
                .snapshotHash("h").publishedBy("t").build());
    }

    private void snapshotAB() {
        snapshot("{\"projectId\":\"" + P + "\",\"systemPolicies\":["
                + "{\"policyKey\":\"A\",\"currentValue\":\"secret-value\"},"
                + "{\"policyKey\":\"B\",\"currentValue\":\"secret-value\"}]}");
    }

    private ResultActions query(String user, String project, String env) throws Exception {
        var req = get("/api/v1/projects/{p}/policy-usage", project).session(fixtures.loginAs(user));
        if (env != null) {
            req = req.param("envType", env);
        }
        return mvc.perform(req);
    }

    @Test
    void reportsMissingAndFallback() throws Exception {
        snapshotAB();
        instance("svc-a", "[\"A\",\"B\",\"C\"]", "[\"B\"]");
        query("operator1", P, "DEV").andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotVersion").value(7))
                .andExpect(jsonPath("$.clients[0].clientName").value("svc-a"))
                .andExpect(jsonPath("$.clients[0].liveInstances").value(1))
                .andExpect(jsonPath("$.clients[0].reportingInstances").value(1))
                .andExpect(jsonPath("$.clients[0].missingKeys[0]").value("C"))
                .andExpect(jsonPath("$.clients[0].missingKeys.length()").value(1))
                .andExpect(jsonPath("$.clients[0].fallbackKeys[0]").value("B"));
    }

    @Test
    void mixedOldAndNewInstances() throws Exception {
        snapshotAB();
        instance("svc-a", "[\"A\"]", "[]");
        instance("svc-a", null, null);
        query("operator1", P, "DEV").andExpect(status().isOk())
                .andExpect(jsonPath("$.clients[0].liveInstances").value(2))
                .andExpect(jsonPath("$.clients[0].reportingInstances").value(1))
                .andExpect(jsonPath("$.clients[0].declaredKeys[0]").value("A"));
    }

    @Test
    void unionAcrossReportingInstances() throws Exception {
        snapshotAB();
        instance("svc-a", "[\"A\"]", "[]");
        instance("svc-a", "[\"B\",\"C\"]", "[]");
        query("operator1", P, "DEV").andExpect(status().isOk())
                .andExpect(jsonPath("$.clients[0].reportingInstances").value(2))
                .andExpect(jsonPath("$.clients[0].declaredKeys.length()").value(3))
                .andExpect(jsonPath("$.clients[0].declaredKeys[0]").value("A"))
                .andExpect(jsonPath("$.clients[0].declaredKeys[2]").value("C"));
    }

    @Test
    void staleInstancesExcluded() throws Exception {
        snapshotAB();
        instance("stale", EnvironmentType.DEV, "[\"A\"]", "[]", Duration.ofMinutes(6));
        instance("fresh", EnvironmentType.DEV, "[\"A\"]", "[]", Duration.ofMinutes(4));
        query("operator1", P, "DEV").andExpect(status().isOk())
                .andExpect(jsonPath("$.clients.length()").value(1))
                .andExpect(jsonPath("$.clients[0].clientName").value("fresh"));
    }

    @Test
    void emptyDeclarationIsReportingNotUnknown() throws Exception {
        snapshotAB();
        instance("svc-a", "[]", "[]");
        query("operator1", P, "DEV").andExpect(status().isOk())
                .andExpect(jsonPath("$.clients[0].reportingInstances").value(1))
                .andExpect(jsonPath("$.clients[0].declaredKeys.length()").value(0));
    }

    @Test
    void legacyOnlyClientIsUnknown() throws Exception {
        snapshotAB();
        instance("svc-a", null, null);
        query("operator1", P, "DEV").andExpect(status().isOk())
                .andExpect(jsonPath("$.clients[0].liveInstances").value(1))
                .andExpect(jsonPath("$.clients[0].reportingInstances").value(0))
                .andExpect(jsonPath("$.clients[0].declaredKeys.length()").value(0))
                .andExpect(jsonPath("$.clients[0].missingKeys.length()").value(0))
                .andExpect(jsonPath("$.clients[0].fallbackKeys.length()").value(0));
    }

    @Test
    void noSnapshotMeansAllMissing() throws Exception {
        // 시드 데이터에 sample-service DEV 스냅샷이 있을 수 있으므로 (트랜잭션 롤백) 제거 후 검증
        snapshots.deleteAll(snapshots.findByProjectKeyAndEnvTypeOrderByVersionDesc(P, EnvironmentType.DEV));
        snapshots.flush();
        instance("svc-a", "[\"A\",\"B\"]", "[]");
        query("operator1", P, "DEV").andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotVersion").doesNotExist())
                .andExpect(jsonPath("$.clients[0].missingKeys.length()").value(2))
                .andExpect(jsonPath("$.clients[0].missingKeys[0]").value("A"));
    }

    @Test
    void nullClientNameGrouped() throws Exception {
        snapshotAB();
        instance(null, "[\"A\"]", "[]");
        query("operator1", P, "DEV").andExpect(status().isOk())
                .andExpect(jsonPath("$.clients[0].clientName").value("(이름 없음)"));
    }

    @Test
    void otherEnvExcluded() throws Exception {
        snapshotAB();
        instance("prod-only", EnvironmentType.PROD, "[\"A\"]", "[]", Duration.ofSeconds(10));
        query("operator1", P, "DEV").andExpect(status().isOk())
                .andExpect(jsonPath("$.clients.length()").value(0));
    }

    @Test
    void corruptSnapshotKeepsVersionAndNoMissing() throws Exception {
        snapshot("not-json");
        instance("svc-a", "[\"A\"]", "[]");
        query("operator1", P, "DEV").andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotVersion").value(7))
                .andExpect(jsonPath("$.clients[0].missingKeys.length()").value(0));
    }

    @Test
    void missingEnvTypeIs400() throws Exception {
        query("operator1", P, null).andExpect(status().isBadRequest());
    }

    @Test
    void nonMemberForbidden() throws Exception {
        projects.saveAndFlush(ProjectEntity.builder().projectKey("p-other").name("Other").build());
        query("operator1", "p-other", "DEV").andExpect(status().isForbidden());
    }

    @Test
    void unknownProject404() throws Exception {
        query("admin", "no-such-project", "DEV").andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("응답 본문에 정책 값이 없다")
    void responseCarriesNoPolicyValues() throws Exception {
        snapshotAB();
        instance("svc-a", "[\"A\",\"C\"]", "[\"A\"]");
        String body = query("operator1", P, "DEV").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("secret-value");
    }
}
