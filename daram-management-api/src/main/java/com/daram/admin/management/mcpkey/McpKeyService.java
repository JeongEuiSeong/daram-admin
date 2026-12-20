package com.daram.admin.management.mcpkey;

import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.security.delegation.CredentialType;
import com.daram.admin.management.security.delegation.DelegatedAccessService;
import com.daram.admin.management.security.delegation.DelegatedPrincipal;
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
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MCP 키 발급·목록·폐기·인증. 원문 키는 발급 응답에만 존재하며 저장·로그·예외 메시지에 남기지 않는다.
 * 키 주인의 계정 상태는 여기서 보지 않는다(요청마다 DelegatedAccessService 가 확인한다).
 */
@Service
@RequiredArgsConstructor
public class McpKeyService {

    static final String SCOPE_REPORTS_READ = "reports:read";

    private static final Pattern KEY = Pattern.compile("^dmk_([A-Za-z0-9]{8})_([A-Za-z0-9]{32})$");
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final int PREFIX_LEN = 8;
    private static final int SECRET_LEN = 32;
    private static final int MAX_NAME_LEN = 60;
    private static final Duration EXPIRING_SOON = Duration.ofDays(7);
    private static final Duration LAST_USED_INTERVAL = Duration.ofMinutes(1);

    private final McpKeyRepository keyRepository;
    private final UserRepository userRepository;
    private final DelegatedAccessService delegatedAccessService;
    private final AuditLogService auditLogService;
    private final McpKeyProperties properties;
    private final Clock clock;

    private final SecureRandom random = new SecureRandom();

    @Transactional
    public IssuedMcpKey issue(Long userId, String name, Set<String> projectKeys, Integer expiryDays, String actor) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty() || cleanName.length() > MAX_NAME_LEN) {
            throw new IllegalArgumentException("키 이름은 1~" + MAX_NAME_LEN + "자여야 합니다.");
        }
        int days = expiryDays == null ? properties.getDefaultExpiryDays() : expiryDays;
        if (days < 1 || days > properties.getMaxExpiryDays()) {
            throw new IllegalArgumentException("만료일은 1~" + properties.getMaxExpiryDays() + "일 사이여야 합니다.");
        }
        if (projectKeys == null || projectKeys.isEmpty()
                || projectKeys.stream().anyMatch(k -> k == null || k.isBlank())) {
            throw new IllegalArgumentException("키를 적용할 프로젝트를 하나 이상 선택해야 합니다.");
        }
        // 활성 키 수를 세기 전에 사용자 행을 잠가, 동시 발급이 상한을 넘기지 못하게 한다.
        UserEntity owner = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));
        Instant now = Instant.now(clock);
        long active = keyRepository.countByUserIdAndStatusAndExpiresAtAfter(userId, McpKeyStatus.ACTIVE, now);
        if (active >= properties.getMaxActiveKeys()) {
            throw new IllegalStateException("활성 MCP 키는 최대 " + properties.getMaxActiveKeys() + "개까지 만들 수 있습니다.");
        }
        Set<String> requested = Set.copyOf(projectKeys);
        DelegatedPrincipal probe = new DelegatedPrincipal(owner.getId(), owner.getUsername(),
                CredentialType.MCP_KEY, null, null, Set.of(SCOPE_REPORTS_READ), requested);
        if (!delegatedAccessService.accessibleProjects(probe).containsAll(requested)) {
            throw new IllegalArgumentException("접근할 수 없는 프로젝트가 포함되어 있습니다.");
        }

        String prefix;
        do {
            prefix = randomString(PREFIX_LEN);
        } while (keyRepository.findByKeyPrefix(prefix).isPresent());
        String rawKey = "dmk_" + prefix + "_" + randomString(SECRET_LEN);
        Instant expiresAt = now.plus(Duration.ofDays(days));
        McpKeyEntity saved = keyRepository.saveAndFlush(McpKeyEntity.builder()
                .userId(userId).name(cleanName).keyPrefix(prefix).keyHash(sha256Hex(rawKey))
                .scopes(Set.of(SCOPE_REPORTS_READ)).projectKeys(requested)
                .status(McpKeyStatus.ACTIVE).createdAt(now).expiresAt(expiresAt).build());
        auditLogService.log("MCP_KEY_ISSUED", "McpKey", String.valueOf(saved.getId()), actor,
                "{\"prefix\":\"" + prefix + "\",\"projects\":" + jsonArray(requested)
                        + ",\"expiresAt\":\"" + expiresAt + "\"}");
        return new IssuedMcpKey(saved.getId(), cleanName, prefix, rawKey, expiresAt);
    }

    @Transactional(readOnly = true)
    public List<McpKeyView> list(Long userId) {
        Instant now = Instant.now(clock);
        return keyRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(k -> new McpKeyView(k.getId(), k.getName(), k.getKeyPrefix(), Set.copyOf(k.getProjectKeys()),
                        k.getStatus().name(), k.getCreatedAt(), k.getExpiresAt(), k.getLastUsedAt(),
                        k.getStatus() == McpKeyStatus.ACTIVE && k.getExpiresAt().isAfter(now)
                                && !k.getExpiresAt().isAfter(now.plus(EXPIRING_SOON))))
                .toList();
    }

    @Transactional
    public void revoke(Long userId, Long keyId, String actor) {
        McpKeyEntity key = keyRepository.findById(keyId)
                .filter(k -> k.getUserId().equals(userId))
                .orElseThrow(() -> new IllegalArgumentException("키를 찾을 수 없습니다."));
        if (key.getStatus() == McpKeyStatus.REVOKED) {
            return; // 멱등: 이미 폐기된 키는 감사 로그를 중복 기록하지 않는다.
        }
        key.setStatus(McpKeyStatus.REVOKED);
        key.setRevokedAt(Instant.now(clock));
        key.setRevokedBy(actor);
        keyRepository.saveAndFlush(key);
        auditLogService.log("MCP_KEY_REVOKED", "McpKey", String.valueOf(keyId), actor,
                "{\"prefix\":\"" + key.getKeyPrefix() + "\"}");
    }

    @Transactional(readOnly = true)
    public Optional<DelegatedPrincipal> authenticate(String rawKey) {
        if (rawKey == null) {
            return Optional.empty();
        }
        Matcher m = KEY.matcher(rawKey);
        if (!m.matches()) {
            return Optional.empty();
        }
        Optional<McpKeyEntity> found = keyRepository.findByKeyPrefix(m.group(1));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        McpKeyEntity key = found.get();
        boolean hashMatches = MessageDigest.isEqual(
                key.getKeyHash().getBytes(StandardCharsets.UTF_8), sha256Hex(rawKey).getBytes(StandardCharsets.UTF_8));
        if (!hashMatches || key.getStatus() != McpKeyStatus.ACTIVE
                || !Instant.now(clock).isBefore(key.getExpiresAt())) {
            return Optional.empty();
        }
        return Optional.of(new DelegatedPrincipal(key.getUserId(), usernameOf(key.getUserId()),
                CredentialType.MCP_KEY, key.getId(), "dmk_" + key.getKeyPrefix(),
                key.getScopes(), key.getProjectKeys()));
    }

    /** 같은 키에 대해 1분에 한 번만 last_used_* 를 쓴다. 로그인 시각은 건드리지 않는다. */
    @Transactional
    public void touch(Long keyId, String ip, Instant now) {
        keyRepository.touchLastUsed(keyId, now, ip, now.minus(LAST_USED_INTERVAL));
    }

    private String usernameOf(Long userId) {
        return userRepository.findById(userId).map(UserEntity::getUsername).orElse(null);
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

    private static String jsonArray(Set<String> values) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (String v : new TreeSet<>(values)) {
            if (!first) {
                sb.append(',');
            }
            sb.append('"').append(v.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
            first = false;
        }
        return sb.append(']').toString();
    }
}
