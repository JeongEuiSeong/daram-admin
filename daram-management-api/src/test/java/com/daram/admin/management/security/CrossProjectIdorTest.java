package com.daram.admin.management.security;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.BatchTriggerType;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.enums.SecretProviderType;
import com.daram.admin.management.domain.BatchJobExecutionEntity;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.SecretEntity;
import com.daram.admin.management.repository.BatchJobExecutionRepository;
import com.daram.admin.management.repository.BatchTriggerCommandRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.SecretRepository;
import com.daram.admin.management.support.SessionFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 경로의 projectKey(멤버십 검사 통과)와 다른 프로젝트의 보조 식별자(refId, executionId)를 섞어
 * 타 프로젝트 자원에 접근하는 IDOR을 막는지 검증한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
class CrossProjectIdorTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private SessionFixtures fixtures;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private SecretRepository secretRepository;
    @Autowired
    private BatchJobExecutionRepository executionRepository;
    @Autowired
    private BatchTriggerCommandRepository commandRepository;

    @BeforeEach
    void setUp() {
        projectRepository.saveAndFlush(ProjectEntity.builder().projectKey("p-other").name("Other").build());
    }

    @Test
    @DisplayName("sample-service OPERATOR가 sample-service 경로로 p-other 시크릿을 삭제할 수 없다 (404, 시크릿 유지)")
    void cannotDeleteOtherProjectSecretViaOwnPath() throws Exception {
        secretRepository.saveAndFlush(SecretEntity.builder()
                .refId("ref-other-1").projectKey("p-other").envType(EnvironmentType.DEV)
                .secretKey("DB_PASSWORD").encryptedValue("enc").providerType(SecretProviderType.DB_ENCRYPTED)
                .build());

        mvc.perform(delete("/api/v1/secrets/sample-service/DEV/{refId}", "ref-other-1")
                        .session(fixtures.loginAs("operator1")))
                .andExpect(status().isNotFound());
        assertThat(secretRepository.findByRefId("ref-other-1")).isPresent();

        // envType 불일치도 동일하게 404
        secretRepository.saveAndFlush(SecretEntity.builder()
                .refId("ref-own-prod").projectKey("sample-service").envType(EnvironmentType.PROD)
                .secretKey("API_KEY").encryptedValue("enc").providerType(SecretProviderType.DB_ENCRYPTED)
                .build());
        mvc.perform(delete("/api/v1/secrets/sample-service/DEV/{refId}", "ref-own-prod")
                        .session(fixtures.loginAs("operator1")))
                .andExpect(status().isNotFound());
        assertThat(secretRepository.findByRefId("ref-own-prod")).isPresent();

        // 존재하지 않는 refId도 같은 404 (존재 여부 노출 없음)
        mvc.perform(delete("/api/v1/secrets/sample-service/DEV/{refId}", "no-such-ref")
                        .session(fixtures.loginAs("operator1")))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("자기 프로젝트의 시크릿은 삭제된다 (204)")
    void canDeleteOwnSecret() throws Exception {
        secretRepository.saveAndFlush(SecretEntity.builder()
                .refId("ref-own-1").projectKey("sample-service").envType(EnvironmentType.DEV)
                .secretKey("TOKEN").encryptedValue("enc").providerType(SecretProviderType.DB_ENCRYPTED)
                .build());
        mvc.perform(delete("/api/v1/secrets/sample-service/DEV/{refId}", "ref-own-1")
                        .session(fixtures.loginAs("operator1")))
                .andExpect(status().isNoContent());
        assertThat(secretRepository.findByRefId("ref-own-1")).isEmpty();
    }

    @Test
    @DisplayName("p-other 실행 ID로 sample-service 경로 중단 요청 → 미존재와 같은 응답, STOP 명령 미생성")
    void cannotStopOtherProjectExecution() throws Exception {
        executionRepository.saveAndFlush(BatchJobExecutionEntity.builder()
                .executionId("exec-other-1").projectKey("p-other").envType(EnvironmentType.DEV)
                .jobKey("other-job").triggerType(BatchTriggerType.MANUAL).triggeredBy("test")
                .status(BatchExecutionStatus.RUNNING)
                .build());
        long commandsBefore = commandRepository.count();

        // 타 프로젝트 실행 ID와 존재하지 않는 ID가 같은 상태·같은 형식의 메시지를 받는다.
        mvc.perform(post("/api/v1/batches/sample-service/DEV/executions/{id}/stop", "exec-other-1")
                        .session(fixtures.loginAs("operator1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("실행 이력을 찾을 수 없습니다: exec-other-1"));
        mvc.perform(post("/api/v1/batches/sample-service/DEV/executions/{id}/stop", "no-such-exec")
                        .session(fixtures.loginAs("operator1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("실행 이력을 찾을 수 없습니다: no-such-exec"));

        assertThat(commandRepository.count()).isEqualTo(commandsBefore);
        assertThat(executionRepository.findByExecutionId("exec-other-1").orElseThrow().getStatus())
                .isEqualTo(BatchExecutionStatus.RUNNING);
    }

    @Test
    @DisplayName("sample-service DEV 초안이 p-other의 시크릿 refId를 참조하면 검증에 실패한다")
    void draftCannotReferenceOtherProjectSecret() throws Exception {
        secretRepository.saveAndFlush(SecretEntity.builder()
                .refId("ref-other-2").projectKey("p-other").envType(EnvironmentType.DEV)
                .secretKey("DB_PASSWORD").encryptedValue("enc").providerType(SecretProviderType.DB_ENCRYPTED)
                .build());
        String draft = "{\"externalSystems\":[{\"systemId\":\"s1\",\"baseUrl\":\"https://example.com\","
                + "\"secretReference\":{\"refId\":\"ref-other-2\"}}]}";
        String base = "/api/v1/configs/sample-service/DEV";

        mvc.perform(post(base + "/draft").session(fixtures.loginAs("operator1"))
                .contentType("application/json").content(draft)).andExpect(status().isOk());
        mvc.perform(post(base + "/validate").session(fixtures.loginAs("operator1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false));
    }
}
