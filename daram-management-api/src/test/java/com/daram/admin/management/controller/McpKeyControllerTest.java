package com.daram.admin.management.controller;

import com.daram.admin.management.domain.AuditLogEntity;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.mcpkey.IssuedMcpKey;
import com.daram.admin.management.mcpkey.McpKeyEntity;
import com.daram.admin.management.mcpkey.McpKeyRepository;
import com.daram.admin.management.mcpkey.McpKeyService;
import com.daram.admin.management.mcpkey.McpKeyStatus;
import com.daram.admin.management.repository.AuditLogRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.support.SessionFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** MCP 키 관리 API(세션 인증): 본인 키 발급·목록·폐기와 최고 관리자의 다른 사용자 키 목록·폐기. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
@ExtendWith(OutputCaptureExtension.class)
class McpKeyControllerTest {

    private static final String MINE = "/api/v1/auth/me/mcp-keys";
    private static final String P1 = "sample-service";
    private static final String KOREAN = ".*[가-힣].*";

    @Autowired private MockMvc mvc;
    @Autowired private SessionFixtures fixtures;
    @Autowired private UserRepository userRepository;
    @Autowired private McpKeyRepository keyRepository;
    @Autowired private McpKeyService keyService;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private EntityManager em;

    private UserEntity viewer;
    private UserEntity operator;

    @BeforeEach
    void setUp() {
        viewer = userRepository.findByUsername("viewer1").orElseThrow();
        operator = userRepository.findByUsername("operator1").orElseThrow();
    }

    private static String usersPath(Long userId) {
        return "/api/v1/auth/users/" + userId + "/mcp-keys";
    }

    private static String body(String name, String projectKey, String expiryDays) {
        return "{\"name\":\"" + name + "\",\"projectKeys\":[\"" + projectKey + "\"],\"expiryDays\":" + expiryDays + "}";
    }

    private ResultActions postIssue(MockHttpSession session, String json) throws Exception {
        return mvc.perform(post(MINE).session(session).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    /** 실제 요청처럼 다음 호출이 DB 에서 키를 다시 읽도록 영속성 컨텍스트를 비운다. */
    private IssuedMcpKey issueFor(UserEntity u) {
        IssuedMcpKey issued = keyService.issue(u.getId(), "보고서용", Set.of(P1), null, u.getUsername());
        em.flush();
        em.clear();
        return issued;
    }

    private McpKeyStatus statusOf(Long keyId) {
        return keyRepository.findById(keyId).orElseThrow().getStatus();
    }

    private void expire(Long keyId) {
        McpKeyEntity key = keyRepository.findById(keyId).orElseThrow();
        key.setExpiresAt(Instant.now().minus(Duration.ofMinutes(1)));
        keyRepository.saveAndFlush(key);
    }

    private List<AuditLogEntity> audits(String action) {
        return auditLogRepository.findAll().stream().filter(a -> action.equals(a.getAction())).toList();
    }

    @Test
    @DisplayName("발급 응답에만 원문 키가 있고 no-store 가 붙는다. 목록·로그·감사 로그에는 원문이 없다")
    void issueReturnsRawOnceWithNoStore(CapturedOutput output) throws Exception {
        MockHttpSession session = fixtures.loginAs("viewer1");
        String response = postIssue(session, body("아침 보고서", P1, "7"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.rawKey").value(matchesPattern("^dmk_[A-Za-z0-9]{8}_[A-Za-z0-9]{32}$")))
                .andExpect(jsonPath("$.name").value("아침 보고서"))
                .andExpect(jsonPath("$.expiresAt").exists())
                .andReturn().getResponse().getContentAsString();
        JsonNode issued = objectMapper.readTree(response);
        String rawKey = issued.get("rawKey").asText();
        String secret = rawKey.substring(rawKey.lastIndexOf('_') + 1);

        String list = mvc.perform(get(MINE).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(issued.get("id").asLong()))
                .andExpect(jsonPath("$[0].prefix").value(issued.get("prefix").asText()))
                .andExpect(jsonPath("$[0].projectKeys[0]").value(P1))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[0].expiringSoon").value(true))
                .andExpect(jsonPath("$[0].rawKey").doesNotExist())
                .andExpect(jsonPath("$[0].keyHash").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(list).doesNotContain(secret);
        assertThat(output.getAll()).doesNotContain(secret);
        assertThat(audits("MCP_KEY_ISSUED")).isNotEmpty()
                .allSatisfy(a -> assertThat(String.valueOf(a.getDetailJson())).doesNotContain(secret));
    }

    @Test
    @DisplayName("만료일을 생략하면 기본 30일로 발급한다")
    void expiryDefaultsTo30Days() throws Exception {
        String response = postIssue(fixtures.loginAs("viewer1"), "{\"name\":\"a\",\"projectKeys\":[\"" + P1 + "\"]}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Instant expiresAt = Instant.parse(objectMapper.readTree(response).get("expiresAt").asText());
        assertThat(expiresAt).isBetween(Instant.now().plus(Duration.ofDays(29)), Instant.now().plus(Duration.ofDays(31)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "null",
            "[]",
            "{",
            "{}",
            "{\"name\":\"a\",\"projectKeys\":\"문자열\",\"expiryDays\":30}",
            "{\"name\":\"a\",\"projectKeys\":[],\"expiryDays\":30}",
            "{\"name\":\"a\",\"projectKeys\":[null],\"expiryDays\":30}",
            "{\"name\":\"a\",\"projectKeys\":[\"sample-service\",\"no-such-project\"],\"expiryDays\":30}",
            "{\"name\":\"a\",\"projectKeys\":[\"sample-service\\u0000\"],\"expiryDays\":30}",
            "{\"projectKeys\":[\"sample-service\"],\"expiryDays\":30}",
            "{\"name\":\"   \",\"projectKeys\":[\"sample-service\"],\"expiryDays\":30}",
            "{\"name\":\"\\u3000\",\"projectKeys\":[\"sample-service\"],\"expiryDays\":30}",
            "{\"name\":\"a\\u0000b\",\"projectKeys\":[\"sample-service\"],\"expiryDays\":30}",
            "{\"name\":\"a\",\"projectKeys\":[\"sample-service\"],\"expiryDays\":0}",
            "{\"name\":\"a\",\"projectKeys\":[\"sample-service\"],\"expiryDays\":91}",
            "{\"name\":\"a\",\"projectKeys\":[\"sample-service\"],\"expiryDays\":99999999999}",
            "{\"name\":\"a\",\"projectKeys\":[\"sample-service\"],\"expiryDays\":\"한달\"}"
    })
    @DisplayName("잘못된 발급 요청은 읽을 수 있는 한국어 메시지와 함께 400")
    void invalidIssueRequestsAre400(String json) throws Exception {
        for (String username : List.of("viewer1", "admin")) {
            postIssue(fixtures.loginAs(username), json)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value(matchesPattern(KOREAN)));
        }
    }

    @Test
    @DisplayName("60자를 넘는 이름은 400")
    void tooLongNameIs400() throws Exception {
        postIssue(fixtures.loginAs("viewer1"), body("가".repeat(61), P1, "30"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("60")));
    }

    @Test
    @DisplayName("6번째 활성 키는 400")
    void sixthKeyIs400() throws Exception {
        for (int i = 0; i < 5; i++) {
            issueFor(viewer);
        }
        postIssue(fixtures.loginAs("viewer1"), body("여섯", P1, "30"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("최대 5개")));
    }

    @Test
    @DisplayName("본인 키는 폐기할 수 있다")
    void ownerCanRevokeOwnKey() throws Exception {
        Long keyId = issueFor(viewer).id();
        mvc.perform(post(MINE + "/" + keyId + "/revoke").session(fixtures.loginAs("viewer1")))
                .andExpect(status().isOk());
        assertThat(statusOf(keyId)).isEqualTo(McpKeyStatus.REVOKED);
    }

    @Test
    @DisplayName("남의 키, 없는 키, 숫자가 아닌 키 id 폐기는 똑같은 404 로 답한다")
    void foreignAndUnknownKeyIdsLookTheSame() throws Exception {
        Long foreign = issueFor(operator).id();
        MockHttpSession session = fixtures.loginAs("viewer1");
        String first = null;
        for (String id : List.of(String.valueOf(foreign), "99999999", "abc")) {
            String answer = mvc.perform(post(MINE + "/" + id + "/revoke").session(session))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value(matchesPattern(KOREAN)))
                    .andReturn().getResponse().getContentAsString();
            first = first == null ? answer : first;
            assertThat(answer).isEqualTo(first);
        }
        assertThat(statusOf(foreign)).isEqualTo(McpKeyStatus.ACTIVE);
    }

    @Test
    @DisplayName("최고 관리자가 아니면 다른 사용자의 키 목록·폐기는 403 (projectKey 를 붙여도 동일)")
    void viewerCannotListOthersKeys() throws Exception {
        Long keyId = issueFor(operator).id();
        for (String username : List.of("viewer1", "operator1")) {
            MockHttpSession session = fixtures.loginAs(username);
            mvc.perform(get(usersPath(operator.getId())).session(session)).andExpect(status().isForbidden());
            mvc.perform(get(usersPath(operator.getId())).param("projectKey", P1).session(session))
                    .andExpect(status().isForbidden());
            mvc.perform(post(usersPath(operator.getId()) + "/" + keyId + "/revoke").param("projectKey", P1).session(session))
                    .andExpect(status().isForbidden());
        }
        assertThat(statusOf(keyId)).isEqualTo(McpKeyStatus.ACTIVE);
    }

    @Test
    @DisplayName("최고 관리자는 다른 사용자의 키를 보고 폐기할 수 있고, 폐기한 사람이 기록된다")
    void adminCanRevokeOthersKey() throws Exception {
        IssuedMcpKey issued = issueFor(viewer);
        MockHttpSession admin = fixtures.loginAs("admin");
        mvc.perform(get(usersPath(viewer.getId())).session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(issued.id()))
                .andExpect(jsonPath("$[0].rawKey").doesNotExist());
        mvc.perform(post(usersPath(viewer.getId()) + "/" + issued.id() + "/revoke").session(admin))
                .andExpect(status().isOk());
        McpKeyEntity key = keyRepository.findById(issued.id()).orElseThrow();
        assertThat(key.getStatus()).isEqualTo(McpKeyStatus.REVOKED);
        assertThat(key.getRevokedBy()).isEqualTo("admin");
    }

    @Test
    @DisplayName("관리자 폐기에서 keyId 가 userId 의 것이 아니면 404, 없는 사용자의 목록도 404")
    void adminRevokeRequiresMatchingUser() throws Exception {
        Long keyId = issueFor(viewer).id();
        MockHttpSession admin = fixtures.loginAs("admin");
        mvc.perform(post(usersPath(operator.getId()) + "/" + keyId + "/revoke").session(admin))
                .andExpect(status().isNotFound());
        assertThat(statusOf(keyId)).isEqualTo(McpKeyStatus.ACTIVE);
        mvc.perform(get(usersPath(99999999L)).session(admin)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("임시 비밀번호 상태에서는 키 API 를 쓸 수 없다")
    void mustChangePasswordBlocksKeyApi() throws Exception {
        Long keyId = issueFor(viewer).id();
        viewer.setMustChangePassword(true);
        userRepository.saveAndFlush(viewer);
        MockHttpSession session = fixtures.loginAs("viewer1");
        for (ResultActions result : List.of(
                mvc.perform(get(MINE).session(session)),
                postIssue(session, body("a", P1, "30")),
                mvc.perform(post(MINE + "/" + keyId + "/revoke").session(session)))) {
            result.andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("PASSWORD_CHANGE_REQUIRED"));
        }
        assertThat(statusOf(keyId)).isEqualTo(McpKeyStatus.ACTIVE);
    }

    @Test
    @DisplayName("MCP 키(Bearer)로는 키 관리 API 를 쓸 수 없다")
    void mcpKeyDoesNotWorkOnSessionEndpoints() throws Exception {
        UserEntity admin = userRepository.findByUsername("admin").orElseThrow();
        IssuedMcpKey adminKey = issueFor(admin);
        String auth = "Bearer " + adminKey.rawKey();
        for (var request : List.of(
                get(MINE),
                post(MINE).contentType(MediaType.APPLICATION_JSON).content(body("a", P1, "30")),
                post(MINE + "/" + adminKey.id() + "/revoke"),
                get(usersPath(viewer.getId())),
                post(usersPath(admin.getId()) + "/" + adminKey.id() + "/revoke"))) {
            mvc.perform(request.header("Authorization", auth)).andExpect(status().isUnauthorized());
        }
        assertThat(statusOf(adminKey.id())).isEqualTo(McpKeyStatus.ACTIVE);
    }

    @Test
    @DisplayName("사용자 목록의 MCP 키 수는 쓸 수 있는 키(폐기·만료 제외)만 세고 최고 관리자에게만 준다")
    void userListCountsUsableKeysOnly() throws Exception {
        issueFor(viewer);
        issueFor(viewer);
        expire(issueFor(viewer).id());
        keyService.revoke(viewer.getId(), issueFor(viewer).id(), "viewer1");

        mvc.perform(get("/api/v1/auth/users").session(fixtures.loginAs("admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.username=='viewer1')].activeMcpKeyCount").value(2))
                .andExpect(jsonPath("$[?(@.username=='operator1')].activeMcpKeyCount").value(0));
        String operatorView = mvc.perform(get("/api/v1/auth/users").session(fixtures.loginAs("operator1")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        for (JsonNode user : objectMapper.readTree(operatorView)) {
            assertThat(user.path("activeMcpKeyCount").isNumber()).isFalse();
        }
    }

    @Test
    @DisplayName("사용자를 삭제하면 함께 지운 키 수(폐기·만료 포함)를 감사 로그에 남긴다")
    void userDeletionAuditsKeyCount() throws Exception {
        IssuedMcpKey active = issueFor(viewer);
        IssuedMcpKey revoked = issueFor(viewer);
        keyService.revoke(viewer.getId(), revoked.id(), "viewer1");
        String hash = keyRepository.findById(active.id()).orElseThrow().getKeyHash();
        Long viewerId = viewer.getId();

        mvc.perform(delete("/api/v1/auth/users/" + viewerId).session(fixtures.loginAs("admin")))
                .andExpect(status().isOk());
        em.flush();
        em.clear();

        assertThat(keyRepository.countByUserId(viewerId)).isZero();
        List<AuditLogEntity> logs = audits("MCP_KEYS_DELETED_WITH_USER");
        assertThat(logs).hasSize(1);
        AuditLogEntity log = logs.get(0);
        assertThat(log.getTargetId()).isEqualTo(String.valueOf(viewerId));
        assertThat(log.getOperator()).isEqualTo("admin");
        assertThat(objectMapper.readTree(log.getDetailJson()).get("keyCount").asLong()).isEqualTo(2);
        assertThat(log.getDetailJson()).doesNotContain(hash).doesNotContain("dmk_");
    }

    @Test
    @DisplayName("키가 없던 사용자를 삭제하면 키 감사 로그를 남기지 않는다")
    void userDeletionWithoutKeysWritesNoKeyAudit() throws Exception {
        mvc.perform(delete("/api/v1/auth/users/" + viewer.getId()).session(fixtures.loginAs("admin")))
                .andExpect(status().isOk());
        em.flush();
        assertThat(audits("MCP_KEYS_DELETED_WITH_USER")).isEmpty();
    }
}
