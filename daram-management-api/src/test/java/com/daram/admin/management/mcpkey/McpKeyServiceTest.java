package com.daram.admin.management.mcpkey;

import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.repository.AuditLogRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.security.delegation.CredentialType;
import com.daram.admin.management.security.delegation.DelegatedPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 동시 발급 검증을 위해 클래스 트랜잭션을 쓰지 않고, 테스트가 만든 키·감사 로그를 직접 정리한다. */
@SpringBootTest
class McpKeyServiceTest {

    private static final String P1 = "sample-service";

    @Autowired
    private McpKeyService service;
    @Autowired
    private McpKeyRepository keyRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private AuditLogRepository auditLogRepository;
    @Autowired
    private Clock clock;

    private UserEntity viewer;
    private UserEntity admin;
    private long auditBaseline;

    @BeforeEach
    void setUp() {
        viewer = userRepository.findByUsername("viewer1").orElseThrow();
        admin = userRepository.findByUsername("admin").orElseThrow();
        cleanKeys();
        auditBaseline = auditLogRepository.findAll().stream().mapToLong(a -> a.getId()).max().orElse(0);
    }

    @AfterEach
    void cleanKeys() {
        keyRepository.deleteAll(keyRepository.findByUserIdOrderByCreatedAtDesc(viewer.getId()));
        keyRepository.deleteAll(keyRepository.findByUserIdOrderByCreatedAtDesc(admin.getId()));
    }

    private IssuedMcpKey issue(UserEntity u) {
        return service.issue(u.getId(), "보고서용", Set.of(P1), null, u.getUsername());
    }

    @Test
    @DisplayName("발급한 키는 인증되고 DB에는 해시만 저장된다")
    void issuedKeyAuthenticatesAndStoresOnlyHash() {
        IssuedMcpKey issued = issue(viewer);
        assertThat(issued.rawKey()).matches("^dmk_[A-Za-z0-9]{8}_[A-Za-z0-9]{32}$");
        McpKeyEntity stored = keyRepository.findById(issued.id()).orElseThrow();
        assertThat(stored.getKeyHash()).isNotEqualTo(issued.rawKey()).hasSize(64);
        assertThat(stored.getScopes()).containsExactly("reports:read");
        DelegatedPrincipal p = service.authenticate(issued.rawKey()).orElseThrow();
        assertThat(p.userId()).isEqualTo(viewer.getId());
        assertThat(p.credentialType()).isEqualTo(CredentialType.MCP_KEY);
        assertThat(p.credentialId()).isEqualTo(issued.id());
        assertThat(p.projectKeys()).containsExactly(P1);
        assertThat(p.scopes()).containsExactly("reports:read");
        assertThat(p.credentialLabel()).isEqualTo("dmk_" + issued.prefix());
        assertThat(issued.toString()).doesNotContain(issued.rawKey());
    }

    @Test
    @DisplayName("활성 키가 5개면 6번째 발급은 거부된다")
    void sixthActiveKeyRejected() {
        for (int i = 0; i < 5; i++) {
            issue(viewer);
        }
        assertThatThrownBy(() -> issue(viewer)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("폐기·만료된 키는 활성 키 수에서 빠진다")
    void inactiveKeysDoNotCountTowardLimit() {
        IssuedMcpKey first = issue(viewer);
        for (int i = 0; i < 4; i++) {
            issue(viewer);
        }
        service.revoke(viewer.getId(), first.id(), "viewer1");
        assertThat(issue(viewer).id()).isNotNull();
    }

    @Test
    @DisplayName("활성 4개에서 동시에 10개를 발급해도 활성 키는 5개를 넘지 않는다")
    void concurrentIssueNeverExceedsFive() throws Exception {
        for (int i = 0; i < 4; i++) {
            issue(viewer);
        }
        int n = 10;
        var pool = Executors.newFixedThreadPool(n);
        var start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            results.add(pool.submit(() -> {
                start.await();
                try {
                    issue(viewer);
                    return true;
                } catch (IllegalStateException e) {
                    return false;
                }
            }));
        }
        long succeeded = 0;
        try {
            start.countDown();
            for (var f : results) {
                if (f.get(30, TimeUnit.SECONDS)) {
                    succeeded++;
                }
            }
        } finally {
            pool.shutdownNow();
        }
        long active = keyRepository.countByUserIdAndStatusAndExpiresAtAfter(
                viewer.getId(), McpKeyStatus.ACTIVE, Instant.now(clock));
        assertThat(active).isEqualTo(5);
        assertThat(succeeded).isEqualTo(1);
    }

    @Test
    @DisplayName("만료일은 1~90일만 허용하고 null이면 30일이다")
    void expiryBounds() {
        assertThatThrownBy(() -> service.issue(viewer.getId(), "a", Set.of(P1), 0, "v"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(viewer.getId(), "a", Set.of(P1), 91, "v"))
                .isInstanceOf(IllegalArgumentException.class);
        Instant before = Instant.now(clock);
        IssuedMcpKey k = service.issue(viewer.getId(), "a", Set.of(P1), null, "v");
        assertThat(Duration.between(before.plus(Duration.ofDays(30)), k.expiresAt()).abs())
                .isLessThan(Duration.ofSeconds(10));
        IssuedMcpKey k90 = service.issue(viewer.getId(), "a", Set.of(P1), 90, "v");
        assertThat(Duration.between(before.plus(Duration.ofDays(90)), k90.expiresAt()).abs())
                .isLessThan(Duration.ofSeconds(10));
    }

    @Test
    @DisplayName("이름은 trim 후 비어 있거나 60자를 넘으면 거부된다")
    void nameValidation() {
        assertThatThrownBy(() -> service.issue(viewer.getId(), "   ", Set.of(P1), null, "v"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(viewer.getId(), null, Set.of(P1), null, "v"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(viewer.getId(), "가".repeat(61), Set.of(P1), null, "v"))
                .isInstanceOf(IllegalArgumentException.class);
        IssuedMcpKey k = service.issue(viewer.getId(), "  보고서  ", Set.of(P1), null, "v");
        assertThat(k.name()).isEqualTo("보고서");
    }

    @Test
    @DisplayName("접근할 수 없거나 비어 있는 프로젝트는 대상으로 삼을 수 없다")
    void cannotTargetInaccessibleProject() {
        assertThatThrownBy(() -> service.issue(viewer.getId(), "a", Set.of(P1, "nope-project"), null, "v"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(viewer.getId(), "a", Set.of(), null, "v"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(viewer.getId(), "a", null, null, "v"))
                .isInstanceOf(IllegalArgumentException.class);
        Set<String> withBlank = new java.util.HashSet<>(Set.of(P1));
        withBlank.add(" ");
        assertThatThrownBy(() -> service.issue(viewer.getId(), "a", withBlank, null, "v"))
                .isInstanceOf(IllegalArgumentException.class);
        Set<String> withNull = new java.util.HashSet<>(Set.of(P1));
        withNull.add(null);
        assertThatThrownBy(() -> service.issue(viewer.getId(), "a", withNull, null, "v"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("폐기되거나 만료된 키는 인증되지 않는다")
    void revokedOrExpiredKeyDoesNotAuthenticate() {
        IssuedMcpKey revoked = issue(viewer);
        service.revoke(viewer.getId(), revoked.id(), "viewer1");
        assertThat(service.authenticate(revoked.rawKey())).isEmpty();

        IssuedMcpKey expired = issue(viewer);
        McpKeyEntity e = keyRepository.findById(expired.id()).orElseThrow();
        e.setExpiresAt(Instant.now(clock).minusSeconds(1));
        keyRepository.save(e);
        assertThat(service.authenticate(expired.rawKey())).isEmpty();
    }

    @Test
    @DisplayName("prefix가 같아도 비밀이 틀리면 인증되지 않는다")
    void wrongSecretSamePrefixDoesNotAuthenticate() {
        IssuedMcpKey issued = issue(viewer);
        String wrong = "dmk_" + issued.prefix() + "_" + "A".repeat(32);
        assertThat(service.authenticate(wrong)).isEmpty();
        assertThat(service.authenticate(null)).isEmpty();
        assertThat(service.authenticate("dk_" + issued.prefix() + "_" + "A".repeat(32))).isEmpty();
        assertThat(service.authenticate("garbage")).isEmpty();
    }

    @Test
    @DisplayName("다른 사용자의 키는 폐기할 수 없다")
    void revokeOthersKeyRejected() {
        IssuedMcpKey issued = issue(viewer);
        assertThatThrownBy(() -> service.revoke(admin.getId(), issued.id(), "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(service.authenticate(issued.rawKey())).isPresent();
    }

    @Test
    @DisplayName("폐기는 멱등이며 감사 로그를 한 번만 남긴다")
    void revokeIsIdempotent() {
        IssuedMcpKey issued = issue(viewer);
        service.revoke(viewer.getId(), issued.id(), "viewer1");
        service.revoke(viewer.getId(), issued.id(), "viewer1");
        assertThat(auditLogRepository.findAll().stream()
                .filter(a -> a.getId() > auditBaseline && a.getAction().equals("MCP_KEY_REVOKED"))).hasSize(1);
        assertThat(keyRepository.findById(issued.id()).orElseThrow().getStatus()).isEqualTo(McpKeyStatus.REVOKED);
    }

    @Test
    @DisplayName("감사 로그 어디에도 키 원문이 없다")
    void auditDetailNeverContainsRawKey() {
        IssuedMcpKey issued = issue(viewer);
        service.revoke(viewer.getId(), issued.id(), "viewer1");
        String all = auditLogRepository.findAll().stream().filter(a -> a.getId() > auditBaseline)
                .map(a -> a.getAction() + "|" + a.getDetailJson() + "|" + a.getTargetId())
                .reduce("", String::concat);
        assertThat(all).contains("MCP_KEY_ISSUED").contains(issued.prefix()).doesNotContain(issued.rawKey());
        assertThat(all).doesNotContain(issued.rawKey().substring(14));
    }

    @Test
    @DisplayName("목록은 최신순이며 임박 여부와 상태를 담고 원문은 없다")
    void listShowsViewsWithExpiringSoon() {
        service.issue(viewer.getId(), "곧만료", Set.of(P1), 7, "v");
        service.issue(viewer.getId(), "여유", Set.of(P1), 30, "v");
        List<McpKeyView> views = service.list(viewer.getId());
        assertThat(views).hasSize(2);
        assertThat(views).extracting(McpKeyView::name).containsExactlyInAnyOrder("곧만료", "여유");
        assertThat(views.stream().filter(v -> v.name().equals("곧만료")).findFirst().orElseThrow().expiringSoon()).isTrue();
        assertThat(views.stream().filter(v -> v.name().equals("여유")).findFirst().orElseThrow().expiringSoon()).isFalse();
        assertThat(views).allMatch(v -> v.status().equals("ACTIVE") && v.projectKeys().contains(P1));
    }

    @Test
    @DisplayName("touch는 같은 키에 1분에 한 번만 쓰고 마지막 로그인 시각은 건드리지 않는다")
    void touchOncePerMinuteAndNotLogin() {
        IssuedMcpKey issued = issue(viewer);
        Instant loginBefore = userRepository.findById(viewer.getId()).orElseThrow().getLastLoginAt();
        Instant now = Instant.now(clock);
        service.touch(issued.id(), "1.1.1.1", now);
        service.touch(issued.id(), "2.2.2.2", now.plusSeconds(30));
        McpKeyEntity afterTwo = keyRepository.findById(issued.id()).orElseThrow();
        assertThat(afterTwo.getLastUsedIp()).isEqualTo("1.1.1.1");
        service.touch(issued.id(), "3.3.3.3", now.plusSeconds(61));
        McpKeyEntity afterThree = keyRepository.findById(issued.id()).orElseThrow();
        assertThat(afterThree.getLastUsedIp()).isEqualTo("3.3.3.3");
        assertThat(userRepository.findById(viewer.getId()).orElseThrow().getLastLoginAt()).isEqualTo(loginBefore);
    }
}
