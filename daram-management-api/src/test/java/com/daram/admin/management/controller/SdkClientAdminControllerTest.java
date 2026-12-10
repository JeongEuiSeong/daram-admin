package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.repository.AuditLogRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.sdkauth.IssuedKey;
import com.daram.admin.management.sdkauth.SdkClientKeyEntity;
import com.daram.admin.management.sdkauth.SdkClientKeyRepository;
import com.daram.admin.management.sdkauth.SdkClientRepository;
import com.daram.admin.management.sdkauth.SdkClientStatus;
import com.daram.admin.management.sdkauth.SdkKeyService;
import com.daram.admin.management.sdkauth.SdkKeyStatus;
import com.daram.admin.management.sdkauth.SdkKeylessRequestEntity;
import com.daram.admin.management.sdkauth.SdkKeylessRequestRepository;
import com.daram.admin.management.support.SessionFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
class SdkClientAdminControllerTest {

    private static final String ADMIN = "/api/v1/admin/projects/sample-service/sdk-clients";
    private static final String VIEW = "/api/v1/projects/sample-service/sdk-clients";

    @Autowired private MockMvc mvc;
    @Autowired private SessionFixtures fixtures;
    @Autowired private SdkKeyService keyService;
    @Autowired private SdkClientRepository clientRepository;
    @Autowired private SdkClientKeyRepository keyRepository;
    @Autowired private SdkKeylessRequestRepository keylessRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    private static String body(String env, String name) {
        return "{\"envType\":\"" + env + "\",\"clientName\":\"" + name + "\"}";
    }

    private void archive(String key) {
        ProjectEntity p = projectRepository.findByProjectKey(key).orElseThrow();
        p.setStatus(ProjectStatus.ARCHIVED);
        p.setArchivedAt(Instant.now());
        projectRepository.saveAndFlush(p);
    }

    @Test
    @DisplayName("SUPER_ADMIN 은 클라이언트를 만들고 원문 키를 한 번만 받는다 (GET 에는 없다)")
    void superAdminCreatesClientAndGetsRawKeyOnce() throws Exception {
        var admin = fixtures.loginAs("admin");
        MvcResult res = mvc.perform(post(ADMIN).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content(body("DEV", "order-service")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.clientId").isNumber())
                .andExpect(jsonPath("$.clientName").value("order-service"))
                .andExpect(jsonPath("$.keyPrefix").isString())
                .andExpect(jsonPath("$.rawKey").value(startsWith("dk_")))
                .andReturn();
        String raw = com.jayway.jsonpath.JsonPath.read(res.getResponse().getContentAsString(), "$.rawKey");

        MvcResult list = mvc.perform(get(ADMIN).session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clients[0].clientName").value("order-service"))
                .andExpect(jsonPath("$.clients[0].envType").value("DEV"))
                .andExpect(jsonPath("$.clients[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.clients[0].keys[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.clients[0].keys[0].keyPrefix").isString())
                .andExpect(jsonPath("$.keyless").isArray())
                .andReturn();
        String json = list.getResponse().getContentAsString();
        assertThat(json).doesNotContain(raw).doesNotContain("rawKey").doesNotContain("keyHash").doesNotContain("key_hash");
    }

    @Test
    @DisplayName("잘못된 이름 400, 중복 409 SDK_CLIENT_DUPLICATE")
    void invalidNameAndDuplicate() throws Exception {
        var admin = fixtures.loginAs("admin");
        mvc.perform(post(ADMIN).session(admin).contentType(MediaType.APPLICATION_JSON).content(body("DEV", "Bad Name")))
                .andExpect(status().isBadRequest());
        mvc.perform(post(ADMIN).session(admin).contentType(MediaType.APPLICATION_JSON).content(body("DEV", "dup-svc")))
                .andExpect(status().isCreated());
        mvc.perform(post(ADMIN).session(admin).contentType(MediaType.APPLICATION_JSON).content(body("DEV", "dup-svc")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("SDK_CLIENT_DUPLICATE"));
    }

    @Test
    @DisplayName("폐기된 이름은 재등록하면 같은 클라이언트가 새 키로 되살아나고, ACTIVE 이름은 409")
    void revokedNameCanBeReRegistered() throws Exception {
        var admin = fixtures.loginAs("admin");
        var created = mvc.perform(post(ADMIN).session(admin).contentType(MediaType.APPLICATION_JSON).content(body("DEV", "revive-svc")))
                .andExpect(status().isCreated()).andReturn();
        String id = com.jayway.jsonpath.JsonPath.read(created.getResponse().getContentAsString(), "$.clientId").toString();
        mvc.perform(post(ADMIN + "/" + id + "/revoke").session(admin)).andExpect(status().isOk());
        mvc.perform(post(ADMIN).session(admin).contentType(MediaType.APPLICATION_JSON).content(body("DEV", "revive-svc")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.clientId").value(Integer.parseInt(id)));
        mvc.perform(post(ADMIN).session(admin).contentType(MediaType.APPLICATION_JSON).content(body("DEV", "revive-svc")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("SDK_CLIENT_DUPLICATE"));
    }

    @Test
    @DisplayName("OPERATOR/VIEWER 는 관리 API 403")
    void operatorAndViewerForbiddenOnAdmin() throws Exception {
        for (String user : List.of("operator1", "viewer1")) {
            var s = fixtures.loginAs(user);
            mvc.perform(get(ADMIN).session(s)).andExpect(status().isForbidden());
            mvc.perform(post(ADMIN).session(s).contentType(MediaType.APPLICATION_JSON).content(body("DEV", "x-svc")))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    @DisplayName("VIEWER 는 읽기 전용 목록만 본다 (키 필드 없음)")
    void viewerSeesReadOnlyList() throws Exception {
        keyService.createClient("sample-service", EnvironmentType.DEV, "view-svc", "admin");
        var viewer = fixtures.loginAs("viewer1");
        MvcResult res = mvc.perform(get(VIEW).session(viewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].clientName").value("view-svc"))
                .andExpect(jsonPath("$[0].envType").value("DEV"))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andReturn();
        String json = res.getResponse().getContentAsString();
        assertThat(json).doesNotContain("keys").doesNotContain("keyPrefix").doesNotContain("rawKey").doesNotContain("hash");
        // 프로젝트 비멤버는 불가
        mvc.perform(get("/api/v1/projects/no-such-project/sdk-clients").session(viewer)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("다른 프로젝트의 clientId 는 rotate/revoke 모두 404")
    void otherProjectClientId404() throws Exception {
        projectRepository.saveAndFlush(ProjectEntity.builder().projectKey("p-other").name("o").build());
        IssuedKey other = keyService.createClient("p-other", EnvironmentType.DEV, "other-svc", "admin");
        var admin = fixtures.loginAs("admin");
        mvc.perform(post(ADMIN + "/" + other.clientId() + "/rotate").session(admin)).andExpect(status().isNotFound());
        mvc.perform(post(ADMIN + "/" + other.clientId() + "/revoke").session(admin)).andExpect(status().isNotFound());
        mvc.perform(post(ADMIN + "/999999/revoke").session(admin)).andExpect(status().isNotFound());
        assertThat(clientRepository.findById(other.clientId()).orElseThrow().getStatus()).isEqualTo(SdkClientStatus.ACTIVE);
    }

    @Test
    @DisplayName("알 수 없는 projectKey 는 404")
    void unknownProject404() throws Exception {
        var admin = fixtures.loginAs("admin");
        mvc.perform(get("/api/v1/admin/projects/nope-proj/sdk-clients").session(admin)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/admin/projects/nope-proj/sdk-clients").session(admin)
                .contentType(MediaType.APPLICATION_JSON).content(body("DEV", "abc-svc"))).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("ARCHIVED 프로젝트: 생성/rotate 409 PROJECT_ARCHIVED, revoke 와 GET 은 허용")
    void archivedCreateAndRotate409ButRevokeOk() throws Exception {
        IssuedKey c = keyService.createClient("sample-service", EnvironmentType.DEV, "arch-svc", "admin");
        archive("sample-service");
        var admin = fixtures.loginAs("admin");
        mvc.perform(post(ADMIN).session(admin).contentType(MediaType.APPLICATION_JSON).content(body("DEV", "arch-new")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("PROJECT_ARCHIVED"));
        mvc.perform(post(ADMIN + "/" + c.clientId() + "/rotate").session(admin))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("PROJECT_ARCHIVED"));
        mvc.perform(get(ADMIN).session(admin)).andExpect(status().isOk());
        mvc.perform(post(ADMIN + "/" + c.clientId() + "/revoke").session(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        assertThat(clientRepository.findById(c.clientId()).orElseThrow().getStatus()).isEqualTo(SdkClientStatus.REVOKED);
    }

    @Test
    @DisplayName("rotate 기본 유예는 24시간, 범위 밖 400, REVOKED 409")
    void rotateGraceDefault24h() throws Exception {
        IssuedKey c = keyService.createClient("sample-service", EnvironmentType.DEV, "rot-svc", "admin");
        var admin = fixtures.loginAs("admin");
        Instant before = Instant.now();
        mvc.perform(post(ADMIN + "/" + c.clientId() + "/rotate").session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rawKey").value(startsWith("dk_")))
                .andExpect(jsonPath("$.keyPrefix").isString());
        SdkClientKeyEntity retiring = keyRepository.findByClientId(c.clientId()).stream()
                .filter(k -> k.getStatus() == SdkKeyStatus.RETIRING).findFirst().orElseThrow();
        assertThat(Duration.between(before, retiring.getExpiresAt()))
                .isBetween(Duration.ofHours(24).minusMinutes(1), Duration.ofHours(24).plusMinutes(1));

        mvc.perform(post(ADMIN + "/" + c.clientId() + "/rotate").session(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"graceHours\":0}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(ADMIN + "/" + c.clientId() + "/rotate").session(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"graceHours\":169}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(ADMIN + "/" + c.clientId() + "/rotate").session(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"graceHours\":1}"))
                .andExpect(status().isOk());

        mvc.perform(post(ADMIN + "/" + c.clientId() + "/revoke").session(admin)).andExpect(status().isOk());
        mvc.perform(post(ADMIN + "/" + c.clientId() + "/rotate").session(admin)).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("이미 REVOKED 인 클라이언트 revoke 는 멱등 성공이며 감사 로그를 중복 기록하지 않는다")
    void revokeIsIdempotent() throws Exception {
        IssuedKey c = keyService.createClient("sample-service", EnvironmentType.DEV, "idem-svc", "admin");
        var admin = fixtures.loginAs("admin");
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(ADMIN + "/" + c.clientId() + "/revoke").session(admin))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        }
        long audits = auditLogRepository.findAll().stream()
                .filter(a -> a.getAction().equals("SDK_CLIENT_REVOKE") && a.getTargetId().equals(String.valueOf(c.clientId())))
                .count();
        assertThat(audits).isEqualTo(1);
    }

    @Test
    @DisplayName("키 없는 요청 요약은 최근 24시간(last_seen_at)만 나온다")
    void keylessSummaryListed() throws Exception {
        Instant now = Instant.now();
        // 다른 테스트가 커밋한 잔여 행이 있을 수 있어 격리한다(트랜잭션 롤백됨).
        keylessRepository.deleteAll(keylessRepository.findAll().stream()
                .filter(r -> r.getProjectKey().equals("sample-service")).toList());
        keylessRepository.flush();
        keylessRepository.save(SdkKeylessRequestEntity.builder().projectKey("sample-service").envType(EnvironmentType.DEV)
                .instanceId("inst-1").pathGroup("sync").firstSeenAt(now.minus(Duration.ofHours(2)))
                .lastSeenAt(now.minus(Duration.ofHours(1))).hitCount(7).build());
        keylessRepository.save(SdkKeylessRequestEntity.builder().projectKey("sample-service").envType(EnvironmentType.DEV)
                .instanceId("inst-old").pathGroup("sync").firstSeenAt(now.minus(Duration.ofDays(5)))
                .lastSeenAt(now.minus(Duration.ofHours(30))).hitCount(3).build());
        var admin = fixtures.loginAs("admin");
        mvc.perform(get(ADMIN).session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keyless", hasSize(1)))
                .andExpect(jsonPath("$.keyless[0].envType").value("DEV"))
                .andExpect(jsonPath("$.keyless[0].instanceId").value("inst-1"))
                .andExpect(jsonPath("$.keyless[0].pathGroup").value("sync"))
                .andExpect(jsonPath("$.keyless[0].hitCount").value(7))
                .andExpect(jsonPath("$.keyless[0].lastSeenAt").exists());
    }
}
