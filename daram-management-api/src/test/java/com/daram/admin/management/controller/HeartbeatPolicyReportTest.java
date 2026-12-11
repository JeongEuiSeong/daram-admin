package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.domain.RuntimeInstanceEntity;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.RuntimeInstanceRepository;
import com.daram.admin.management.sdkauth.SdkKeyService;
import com.daram.admin.management.service.PolicyKeyListCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class HeartbeatPolicyReportTest {

    private static final String PROJECT = "hb-policy";
    private static final String HDR = "X-Daram-Client-Key";

    @Autowired private MockMvc mvc;
    @Autowired private SdkKeyService keyService;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private RuntimeInstanceRepository instanceRepository;
    @Autowired private PolicyKeyListCodec codec;
    @Autowired private JdbcTemplate jdbc;

    private String key;

    @BeforeEach
    void setUp() {
        projectRepository.save(ProjectEntity.builder().projectKey(PROJECT).name(PROJECT)
                .status(ProjectStatus.ACTIVE).createdAt(Instant.now()).build());
        key = keyService.createClient(PROJECT, EnvironmentType.DEV, "svc-a", "tester").rawKey();
    }

    @AfterEach
    void cleanKeyless() {
        jdbc.update("DELETE FROM sdk_keyless_requests WHERE project_key = ?", PROJECT);
    }

    private ResultActions heartbeat(String extraJson) throws Exception {
        String body = "{\"instanceId\":\"inst-hb\",\"projectKey\":\"" + PROJECT
                + "\",\"envType\":\"DEV\",\"currentVersion\":1" + extraJson + "}";
        return mvc.perform(post("/api/v1/sync/heartbeat").header(HDR, key)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private RuntimeInstanceEntity row() {
        return instanceRepository.findByInstanceId("inst-hb").orElseThrow();
    }

    @Test
    void storesReportedKeys() throws Exception {
        heartbeat(",\"declaredPolicyKeys\":[\"B\",\"A\"],\"fallbackPolicyKeys\":[\"A\"]")
                .andExpect(status().isOk());
        RuntimeInstanceEntity r = row();
        assertThat(codec.decode(r.getDeclaredPolicyKeysJson())).containsExactly("A", "B");
        assertThat(codec.decode(r.getFallbackPolicyKeysJson())).containsExactly("A");
        assertThat(r.getClientName()).isEqualTo("svc-a");
    }

    @Test
    void nullFieldsClearPreviousReport() throws Exception {
        heartbeat(",\"declaredPolicyKeys\":[\"A\"],\"fallbackPolicyKeys\":[\"A\"]").andExpect(status().isOk());
        assertThat(row().getDeclaredPolicyKeysJson()).isNotNull();
        heartbeat("").andExpect(status().isOk());
        RuntimeInstanceEntity r = row();
        assertThat(r.getDeclaredPolicyKeysJson()).isNull();
        assertThat(r.getFallbackPolicyKeysJson()).isNull();
    }

    @Test
    void oversizedListIsTruncatedNotRejected() throws Exception {
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            keys.add("\"key-" + String.format("%04d", i) + "\"");
        }
        keys.add("\"" + "x".repeat(200) + "\"");
        heartbeat(",\"declaredPolicyKeys\":[" + String.join(",", keys) + "]").andExpect(status().isOk());
        assertThat(codec.decode(row().getDeclaredPolicyKeysJson())).hasSize(500);
    }

    @Test
    void legacyHeartbeatStillAccepted() throws Exception {
        heartbeat("").andExpect(status().isOk());
        RuntimeInstanceEntity r = row();
        assertThat(r.getDeclaredPolicyKeysJson()).isNull();
        assertThat(r.getFallbackPolicyKeysJson()).isNull();
    }
}
