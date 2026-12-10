package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.repository.ProjectRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** SDK 클라이언트 키 발급/교체/폐기/검증. 원문 키는 발급·교체 응답에만 존재하며 저장·로그에 남기지 않는다. */
@Service
@RequiredArgsConstructor
public class SdkKeyService {

    private static final Pattern NAME = Pattern.compile("^[a-z0-9-]{3,48}$");
    private static final Pattern KEY = Pattern.compile("^dk_([A-Za-z0-9]{8})_([A-Za-z0-9]{32})$");
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final int PREFIX_LEN = 8;
    private static final int SECRET_LEN = 32;
    private static final int MIN_GRACE_HOURS = 1;
    private static final int MAX_GRACE_HOURS = 168;
    private static final Duration LAST_USED_INTERVAL = Duration.ofMinutes(1);

    private final SdkClientRepository clientRepository;
    private final SdkClientKeyRepository keyRepository;
    private final AuditLogService auditLogService;
    private final ProjectRepository projectRepository;
    private final Clock clock;
    private final EntityManager entityManager;

    private final SecureRandom random = new SecureRandom();

    @Transactional
    public IssuedKey createClient(String projectKey, EnvironmentType envType, String clientName, String actor) {
        if (clientName == null || !NAME.matcher(clientName).matches()) {
            throw new IllegalArgumentException("clientName must match [a-z0-9-]{3,48}");
        }
        assertNotArchived(projectRepository.findByProjectKey(projectKey)
                .orElseThrow(() -> new IllegalArgumentException("project not found: " + projectKey)));
        Instant now = Instant.now(clock);
        SdkClientEntity client;
        // 이름 단위로 먼저 잠근다. 잠금 전에 읽은 상태로 판단하면 동시 재등록 두 건이 모두 REVOKED 를 보고
        // 둘 다 되살려 ACTIVE 키가 2개가 된다. 같은 트랜잭션이 이미 낡은 엔티티를 들고 있을 수 있으므로
        // 잠금 후 refresh 로 커밋된 최신 상태를 다시 읽는다. (행이 없을 때의 동시 신규 등록은 uk_sdk_client 가 막는다.)
        Optional<SdkClientEntity> existing = clientRepository.findByNameForUpdate(projectKey, envType, clientName);
        if (existing.isPresent()) {
            // 폐기된 이름은 같은 행을 되살려(재등록) 새 키를 발급한다. ACTIVE 면 중복.
            client = existing.get();
            entityManager.refresh(client);
            if (client.getStatus() != SdkClientStatus.REVOKED) {
                throw new IllegalStateException("SDK client already exists: " + clientName);
            }
            client.setStatus(SdkClientStatus.ACTIVE);
            client.setRevokedBy(null);
            client.setRevokedAt(null);
            clientRepository.saveAndFlush(client);
        } else {
            client = clientRepository.saveAndFlush(SdkClientEntity.builder()
                    .projectKey(projectKey).envType(envType).clientName(clientName)
                    .status(SdkClientStatus.ACTIVE).createdBy(actor).createdAt(now).build());
        }
        IssuedKey issued = issueKey(client, actor, now);
        auditLogService.log("SDK_CLIENT_CREATE", "SdkClient", String.valueOf(client.getId()), actor,
                detail(clientName, issued.keyPrefix()));
        return issued;
    }

    @Transactional
    public IssuedKey rotate(Long clientId, int graceHours, String actor) {
        if (graceHours < MIN_GRACE_HOURS || graceHours > MAX_GRACE_HOURS) {
            throw new IllegalArgumentException("graceHours must be between 1 and 168");
        }
        SdkClientEntity client = clientRepository.findByIdForUpdate(clientId)
                .orElseThrow(() -> new IllegalArgumentException("SDK client not found: " + clientId));
        if (client.getStatus() == SdkClientStatus.REVOKED) {
            throw new IllegalStateException("SDK client is revoked: " + clientId);
        }
        projectRepository.findByProjectKey(client.getProjectKey()).ifPresent(this::assertNotArchived);
        Instant now = Instant.now(clock);
        Instant expiresAt = now.plus(Duration.ofHours(graceHours));
        for (SdkClientKeyEntity key : keyRepository.findByClientId(clientId)) {
            if (key.getStatus() == SdkKeyStatus.ACTIVE) {
                key.setStatus(SdkKeyStatus.RETIRING);
                key.setExpiresAt(expiresAt);
            }
        }
        keyRepository.flush();
        IssuedKey issued = issueKey(client, actor, now);
        auditLogService.log("SDK_KEY_ROTATE", "SdkClient", String.valueOf(clientId), actor,
                detail(client.getClientName(), issued.keyPrefix()));
        return issued;
    }

    @Transactional
    public void revoke(Long clientId, String actor) {
        SdkClientEntity client = clientRepository.findByIdForUpdate(clientId)
                .orElseThrow(() -> new IllegalArgumentException("SDK client not found: " + clientId));
        if (client.getStatus() == SdkClientStatus.REVOKED) {
            return; // 멱등: 이미 폐기된 클라이언트는 감사 로그를 중복 기록하지 않는다.
        }
        Instant now = Instant.now(clock);
        String lastPrefix = null;
        for (SdkClientKeyEntity key : keyRepository.findByClientId(clientId)) {
            if (key.getStatus() != SdkKeyStatus.REVOKED) {
                key.setStatus(SdkKeyStatus.REVOKED);
                key.setExpiresAt(null);
            }
            lastPrefix = key.getKeyPrefix();
        }
        if (client.getStatus() != SdkClientStatus.REVOKED) {
            client.setStatus(SdkClientStatus.REVOKED);
            client.setRevokedBy(actor);
            client.setRevokedAt(now);
        }
        auditLogService.log("SDK_CLIENT_REVOKE", "SdkClient", String.valueOf(clientId), actor,
                detail(client.getClientName(), lastPrefix));
    }

    @Transactional
    public Optional<SdkPrincipal> authenticate(String rawKey) {
        if (rawKey == null) {
            return Optional.empty();
        }
        Matcher m = KEY.matcher(rawKey);
        if (!m.matches()) {
            return Optional.empty();
        }
        Optional<SdkClientKeyEntity> found = keyRepository.findByKeyPrefix(m.group(1));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        SdkClientKeyEntity key = found.get();
        boolean hashMatches = MessageDigest.isEqual(
                key.getKeyHash().getBytes(StandardCharsets.UTF_8), sha256Hex(rawKey).getBytes(StandardCharsets.UTF_8));
        if (!hashMatches || key.getStatus() == SdkKeyStatus.REVOKED) {
            return Optional.empty();
        }
        Instant now = Instant.now(clock);
        if (key.getStatus() == SdkKeyStatus.RETIRING
                && (key.getExpiresAt() == null || !now.isBefore(key.getExpiresAt()))) {
            keyRepository.revokeIfRetiring(key.getId(), SdkKeyStatus.RETIRING, SdkKeyStatus.REVOKED);
            return Optional.empty();
        }
        Optional<SdkClientEntity> clientOpt = clientRepository.findById(key.getClientId());
        if (clientOpt.isEmpty() || clientOpt.get().getStatus() != SdkClientStatus.ACTIVE) {
            return Optional.empty();
        }
        SdkClientEntity client = clientOpt.get();
        // 엔티티 dirty-checking 으로 쓰지 않는다(동시 revoke/rotate 결과를 덮어쓸 수 있음). 조건부 갱신만 사용.
        SdkPrincipal principal = new SdkPrincipal(client.getId(), client.getClientName(),
                client.getProjectKey(), client.getEnvType());
        Instant threshold = now.minus(LAST_USED_INTERVAL);
        keyRepository.touchLastUsed(key.getId(), now, threshold);
        clientRepository.touchLastUsed(client.getId(), now, threshold);
        return Optional.of(principal);
    }

    private void assertNotArchived(ProjectEntity project) {
        if (project.getStatus() == ProjectStatus.ARCHIVED) {
            throw new SdkProjectArchivedException(project.getProjectKey());
        }
    }

    private IssuedKey issueKey(SdkClientEntity client, String actor, Instant now) {
        String prefix;
        do {
            prefix = randomString(PREFIX_LEN);
        } while (keyRepository.findByKeyPrefix(prefix).isPresent());
        String rawKey = "dk_" + prefix + "_" + randomString(SECRET_LEN);
        keyRepository.saveAndFlush(SdkClientKeyEntity.builder()
                .clientId(client.getId()).keyPrefix(prefix).keyHash(sha256Hex(rawKey))
                .status(SdkKeyStatus.ACTIVE).createdBy(actor).createdAt(now).build());
        return new IssuedKey(client.getId(), client.getClientName(), prefix, rawKey);
    }

    private String randomString(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    private static String sha256Hex(String s) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String detail(String clientName, String keyPrefix) {
        return "{\"clientName\":\"" + clientName + "\",\"keyPrefix\":"
                + (keyPrefix == null ? "null" : "\"" + keyPrefix + "\"") + "}";
    }
}
