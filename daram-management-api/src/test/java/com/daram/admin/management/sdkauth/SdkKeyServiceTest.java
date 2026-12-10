package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@SpringBootTest
@Transactional
class SdkKeyServiceTest {

    private static final String PROJECT = "sample-service";
    private static final Instant T0 = Instant.parse("2026-12-10T00:00:00Z");

    @Autowired private SdkKeyService service;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private jakarta.persistence.EntityManager em;
    @Autowired private SdkClientRepository clientRepository;
    @Autowired private SdkClientKeyRepository keyRepository;
    @Autowired private org.springframework.transaction.PlatformTransactionManager txManager;
    @MockBean private Clock clock;

    @BeforeEach
    void fixClock() {
        setNow(T0);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    }

    private void setNow(Instant t) {
        when(clock.instant()).thenReturn(t);
    }

    private String hash(String s) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void createReturnsRawKeyOnceAndStoresHashOnly() throws Exception {
        IssuedKey k = service.createClient(PROJECT, EnvironmentType.DEV, "ysg-batch", "tester");

        assertThat(k.rawKey()).matches("^dk_[A-Za-z0-9]{8}_[A-Za-z0-9]{32}$");
        assertThat(k.toString()).doesNotContain(k.rawKey()).contains("***");
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM sdk_client_keys WHERE client_id = ?", k.clientId());
        assertThat(row.get("KEY_HASH")).isEqualTo(hash(k.rawKey()));
        assertThat(row.get("KEY_PREFIX")).isEqualTo(k.keyPrefix());
        assertThat(row.values().stream().map(String::valueOf)).noneMatch(v -> v.contains(k.rawKey()));
        List<Map<String, Object>> clients = jdbc.queryForList("SELECT * FROM sdk_clients WHERE id = ?", k.clientId());
        assertThat(clients.toString()).doesNotContain(k.rawKey());
        List<Map<String, Object>> audit = jdbc.queryForList("SELECT * FROM audit_logs WHERE action = 'SDK_CLIENT_CREATE'");
        assertThat(audit).hasSize(1);
        assertThat(audit.toString()).doesNotContain(k.rawKey()).contains(k.keyPrefix()).contains("ysg-batch");
    }

    @Test
    void invalidClientNameRejected() {
        for (String bad : new String[]{"AB", "has space", "a".repeat(49)}) {
            assertThatThrownBy(() -> service.createClient(PROJECT, EnvironmentType.DEV, bad, "tester"))
                    .as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void duplicateClientNameRejected() {
        service.createClient(PROJECT, EnvironmentType.DEV, "dup-client", "tester");
        assertThatThrownBy(() -> service.createClient(PROJECT, EnvironmentType.DEV, "dup-client", "tester"))
                .isInstanceOf(IllegalStateException.class);
        // 다른 env 에서는 허용
        assertThat(service.createClient(PROJECT, EnvironmentType.QA, "dup-client", "tester")).isNotNull();
    }

    @Test
    void authenticateValidKeyReturnsPrincipal() {
        IssuedKey k = service.createClient(PROJECT, EnvironmentType.QA, "auth-client", "tester");

        SdkPrincipal p = service.authenticate(k.rawKey()).orElseThrow();

        assertThat(p).isEqualTo(new SdkPrincipal(k.clientId(), "auth-client", PROJECT, EnvironmentType.QA));
        assertThat(service.authenticate(null)).isEmpty();
        assertThat(service.authenticate("garbage")).isEmpty();
        assertThat(service.authenticate("dk_zzzzzzzz_" + "a".repeat(32))).isEmpty();
    }

    @Test
    void lastUsedUpdatedAtMostOncePerMinute() {
        IssuedKey k = service.createClient(PROJECT, EnvironmentType.DEV, "used-client", "tester");
        service.authenticate(k.rawKey());
        assertThat(lastUsed(k.clientId())).isEqualTo(T0);

        setNow(T0.plusSeconds(59));
        service.authenticate(k.rawKey());
        assertThat(lastUsed(k.clientId())).isEqualTo(T0);

        setNow(T0.plusSeconds(60));
        service.authenticate(k.rawKey());
        assertThat(lastUsed(k.clientId())).isEqualTo(T0.plusSeconds(60));
    }

    private Instant lastUsed(Long clientId) {
        em.flush();
        return jdbc.queryForObject("SELECT last_used_at FROM sdk_clients WHERE id = ?", java.sql.Timestamp.class, clientId)
                .toInstant();
    }

    @Test
    void wrongSecretSamePrefixFails() {
        IssuedKey k = service.createClient(PROJECT, EnvironmentType.DEV, "wrong-secret", "tester");
        String forged = "dk_" + k.keyPrefix() + "_" + "A".repeat(32);

        assertThat(service.authenticate(forged)).isEmpty();
        assertThat(service.authenticate(k.rawKey())).isPresent();
    }

    @Test
    void rotateKeepsOldKeyDuringGrace() {
        IssuedKey oldKey = service.createClient(PROJECT, EnvironmentType.DEV, "rotate-client", "tester");
        IssuedKey newKey = service.rotate(oldKey.clientId(), 24, "tester");

        assertThat(newKey.keyPrefix()).isNotEqualTo(oldKey.keyPrefix());
        assertThat(service.authenticate(oldKey.rawKey())).isPresent();
        assertThat(service.authenticate(newKey.rawKey())).isPresent();
        assertThat(jdbc.queryForObject("SELECT status FROM sdk_client_keys WHERE key_prefix = ?", String.class,
                oldKey.keyPrefix())).isEqualTo("RETIRING");

        setNow(T0.plusSeconds(24 * 3600).minusSeconds(1));
        assertThat(service.authenticate(oldKey.rawKey())).isPresent();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'SDK_KEY_ROTATE'", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void retiringKeyExpiresAtBoundary() {
        IssuedKey oldKey = service.createClient(PROJECT, EnvironmentType.DEV, "expire-client", "tester");
        IssuedKey newKey = service.rotate(oldKey.clientId(), 1, "tester");

        setNow(T0.plusSeconds(3600));

        assertThat(service.authenticate(oldKey.rawKey())).isEmpty();
        em.flush();
        assertThat(jdbc.queryForObject("SELECT status FROM sdk_client_keys WHERE key_prefix = ?", String.class,
                oldKey.keyPrefix())).isEqualTo("REVOKED");
        assertThat(service.authenticate(newKey.rawKey())).isPresent();
    }

    @Test
    void reRegisterRevokedNameRevivesClientWithNewKey() {
        IssuedKey first = service.createClient(PROJECT, EnvironmentType.DEV, "revive-client", "tester");
        service.revoke(first.clientId(), "tester");
        em.flush();

        IssuedKey second = service.createClient(PROJECT, EnvironmentType.DEV, "revive-client", "admin2");

        assertThat(second.clientId()).isEqualTo(first.clientId());
        assertThat(second.rawKey()).isNotEqualTo(first.rawKey());
        em.flush();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM sdk_clients WHERE id = ?", first.clientId());
        assertThat(row.get("STATUS")).isEqualTo("ACTIVE");
        assertThat(row.get("REVOKED_BY")).isNull();
        assertThat(row.get("REVOKED_AT")).isNull();
        assertThat(service.authenticate(first.rawKey())).isEmpty();
        assertThat(service.authenticate(second.rawKey())).isPresent();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sdk_client_keys WHERE client_id = ? AND status = 'ACTIVE'",
                Long.class, first.clientId())).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sdk_client_keys WHERE client_id = ? AND status = 'REVOKED'",
                Long.class, first.clientId())).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'SDK_CLIENT_CREATE'",
                Long.class)).isEqualTo(2L);
        // 되살린 뒤 다시 만들면 ACTIVE 중복
        assertThatThrownBy(() -> service.createClient(PROJECT, EnvironmentType.DEV, "revive-client", "tester"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void revokeInvalidatesAllKeys() {
        IssuedKey oldKey = service.createClient(PROJECT, EnvironmentType.DEV, "revoke-client", "tester");
        IssuedKey newKey = service.rotate(oldKey.clientId(), 24, "tester");

        service.revoke(oldKey.clientId(), "tester");

        assertThat(service.authenticate(oldKey.rawKey())).isEmpty();
        assertThat(service.authenticate(newKey.rawKey())).isEmpty();
        em.flush();
        assertThatThrownBy(() -> service.rotate(oldKey.clientId(), 24, "tester"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM sdk_clients WHERE id = ?", String.class, oldKey.clientId()))
                .isEqualTo("REVOKED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'SDK_CLIENT_REVOKE'", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void graceOutOfRangeRejected() {
        IssuedKey k = service.createClient(PROJECT, EnvironmentType.DEV, "grace-client", "tester");
        assertThatThrownBy(() -> service.rotate(k.clientId(), 0, "tester")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.rotate(k.clientId(), 169, "tester")).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.rotate(k.clientId(), 168, "tester")).isNotNull();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentRotateLeavesOneActive() throws Exception {
        IssuedKey first = service.createClient(PROJECT, EnvironmentType.DEV, "concurrent-client", "tester");
        Long clientId = first.clientId();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<IssuedKey>> futures = List.of(
                    pool.submit(() -> { start.await(); return service.rotate(clientId, 24, "t1"); }),
                    pool.submit(() -> { start.await(); return service.rotate(clientId, 24, "t2"); }));
            start.countDown();
            for (Future<IssuedKey> f : futures) {
                f.get(10, java.util.concurrent.TimeUnit.SECONDS);
            }
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sdk_client_keys WHERE client_id = ? AND status = 'ACTIVE'", Long.class, clientId))
                    .isEqualTo(1L);
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sdk_client_keys WHERE client_id = ? AND status = 'RETIRING'", Long.class, clientId))
                    .isEqualTo(2L);
        } finally {
            pool.shutdownNow();
            jdbc.update("DELETE FROM audit_logs WHERE target_type = 'SdkClient' AND target_id = ?", String.valueOf(clientId));
            jdbc.update("DELETE FROM sdk_clients WHERE id = ?", clientId);
        }
    }

    /** 낡은(stale) 엔티티를 쥔 authenticate 가 커밋된 revoke 를 되살리지 못해야 한다(lost update 방지). */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void authenticateDoesNotResurrectRevokedKey() throws Exception {
        IssuedKey k = service.createClient(PROJECT, EnvironmentType.DEV, "resurrect-client", "tester");
        Long clientId = k.clientId();
        var tx = new org.springframework.transaction.support.TransactionTemplate(txManager);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            tx.executeWithoutResult(s -> {
                // 이 트랜잭션이 ACTIVE 상태의 키/클라이언트를 먼저 읽어 둔다
                assertThat(keyRepository.findByKeyPrefix(k.keyPrefix()).orElseThrow().getStatus()).isEqualTo(SdkKeyStatus.ACTIVE);
                assertThat(clientRepository.findById(clientId).orElseThrow().getStatus()).isEqualTo(SdkClientStatus.ACTIVE);
                try {
                    pool.submit(() -> service.revoke(clientId, "t2")).get(10, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                setNow(T0.plusSeconds(120));
                service.authenticate(k.rawKey()); // 낡은 엔티티 기반이지만 status 를 쓰면 안 된다
            });
            assertThat(jdbc.queryForObject("SELECT status FROM sdk_client_keys WHERE client_id = ?", String.class, clientId))
                    .isEqualTo("REVOKED");
            assertThat(jdbc.queryForObject("SELECT status FROM sdk_clients WHERE id = ?", String.class, clientId))
                    .isEqualTo("REVOKED");
            assertThat(service.authenticate(k.rawKey())).isEmpty();
        } finally {
            pool.shutdownNow();
            jdbc.update("DELETE FROM audit_logs WHERE target_type = 'SdkClient' AND target_id = ?", String.valueOf(clientId));
            jdbc.update("DELETE FROM sdk_clients WHERE id = ?", clientId);
        }
    }

    /**
     * 폐기된 이름의 동시 재등록: 늦게 들어온 요청이 잠금 전에 읽어 둔 REVOKED 상태(낡은 엔티티)로
     * 한 번 더 되살려 ACTIVE 키가 2개가 되면 안 된다. 잠금 후 최신 상태를 다시 읽어 "이미 존재"로 거부해야 한다.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentReRegisterOfRevokedNameIssuesOnlyOneActiveKey() throws Exception {
        String name = "revive-race";
        IssuedKey original = service.createClient(PROJECT, EnvironmentType.DEV, name, "tester");
        Long clientId = original.clientId();
        service.revoke(clientId, "tester");
        var tx = new org.springframework.transaction.support.TransactionTemplate(txManager);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
                // 늦은 요청: 먼저 REVOKED 상태를 읽어 영속성 컨텍스트에 들고 있다
                assertThat(clientRepository.findByProjectKeyAndEnvTypeAndClientName(PROJECT, EnvironmentType.DEV, name)
                        .orElseThrow().getStatus()).isEqualTo(SdkClientStatus.REVOKED);
                try {
                    // 그 사이 다른 요청이 같은 이름을 되살려 커밋한다
                    pool.submit(() -> service.createClient(PROJECT, EnvironmentType.DEV, name, "t1"))
                            .get(10, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
                service.createClient(PROJECT, EnvironmentType.DEV, name, "t2");
            })).isInstanceOf(IllegalStateException.class).hasMessageContaining("already exists");

            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sdk_client_keys WHERE client_id = ? AND status = 'ACTIVE'", Long.class, clientId))
                    .isEqualTo(1L);
            assertThat(jdbc.queryForObject("SELECT status FROM sdk_clients WHERE id = ?", String.class, clientId))
                    .isEqualTo("ACTIVE");
        } finally {
            pool.shutdownNow();
            jdbc.update("DELETE FROM audit_logs WHERE target_type = 'SdkClient' AND target_id = ?", String.valueOf(clientId));
            jdbc.update("DELETE FROM sdk_clients WHERE id = ?", clientId);
        }
    }
}
