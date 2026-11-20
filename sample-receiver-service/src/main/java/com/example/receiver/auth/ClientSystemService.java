package com.example.receiver.auth;

import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.model.ExternalSystemModel;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
@RequiredArgsConstructor
@Slf4j
public class ClientSystemService {

    private final LocalSnapshotStore snapshotStore;

    // 클라이언트 ID별 시스템 메타데이터 저장소
    private final Map<String, ClientSystemInfo> clientRegistry = new ConcurrentHashMap<>();

    // 시크릿 저장소 모의 Vault (refId -> 평문) (Daram 봉투암호화 DB/Vault와 연동)
    private final Map<String, String> secretVault = new ConcurrentHashMap<>();

    {
        // 1. PG 결제 클라이언트 초기 등록 (초기에는 key-v1 단독 활성)
        ClientSystemInfo pgClient = ClientSystemInfo.builder()
                .clientId("client-pg-01")
                .name("나이스페이 PG 결제 연동")
                .authType("BASIC")
                .enabled(true)
                .rateLimitTps(200)
                .secrets(new CopyOnWriteArrayList<>())
                .build();

        pgClient.addSecret(ClientSecretItem.builder()
                .keyId("key-v1")
                .secretRefId("sec-pg-01-v1")
                .status(ClientSecretItem.SecretStatus.ACTIVE)
                .issuedAt(Instant.now().minusSeconds(86400)) // 1일 전 발급
                .build());
        secretVault.put("sec-pg-01-v1", "pg_secret_9999!");

        clientRegistry.put(pgClient.getClientId(), pgClient);

        // 2. CJ대한통운 물류 클라이언트
        ClientSystemInfo logiClient = ClientSystemInfo.builder()
                .clientId("client-logistics-01")
                .name("CJ대한통운 물류 배송 연동")
                .authType("API_KEY")
                .enabled(true)
                .rateLimitTps(100)
                .secrets(new CopyOnWriteArrayList<>())
                .build();

        logiClient.addSecret(ClientSecretItem.builder()
                .keyId("key-v1")
                .secretRefId("sec-logi-01-v1")
                .status(ClientSecretItem.SecretStatus.ACTIVE)
                .issuedAt(Instant.now())
                .build());
        secretVault.put("sec-logi-01-v1", "logi_key_1111");

        clientRegistry.put(logiClient.getClientId(), logiClient);
    }

    /**
     * 클라이언트 시스템 정보 조회
     */
    public ClientSystemInfo findClient(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            return null;
        }

        // 1. 로컬 레지스트리에서 우선 확인 (복수 키 상태 추적)
        ClientSystemInfo registered = clientRegistry.get(clientId);
        if (registered != null) {
            return registered;
        }

        // 2. Daram 스냅샷에서 확인
        ConfigurationSnapshot snapshot = snapshotStore.get();
        if (snapshot != null) {
            ExternalSystemModel externalSystem = snapshot.findExternalSystem(clientId);
            if (externalSystem != null) {
                String refId = externalSystem.getSecretReference() != null ?
                        externalSystem.getSecretReference().getRefId() : null;

                ClientSystemInfo info = ClientSystemInfo.builder()
                        .clientId(externalSystem.getSystemId())
                        .name(externalSystem.getName())
                        .authType(externalSystem.getAuthType() != null ? externalSystem.getAuthType().name() : "NO_AUTH")
                        .enabled(true)
                        .secrets(new CopyOnWriteArrayList<>())
                        .build();

                if (refId != null) {
                    info.addSecret(ClientSecretItem.builder()
                            .keyId("key-snapshot-v1")
                            .secretRefId(refId)
                            .status(ClientSecretItem.SecretStatus.ACTIVE)
                            .issuedAt(Instant.now())
                            .build());
                }
                clientRegistry.put(clientId, info);
                return info;
            }
        }

        return null;
    }

    /**
     * 신규 시크릿 발급 (무중단 전환을 위해 ACTIVE 상태로 추가)
     */
    public ClientSecretItem issueNewSecret(String clientId, String keyId, String secretRefId, String plainValue) {
        ClientSystemInfo client = findClient(clientId);
        if (client == null) {
            throw new IllegalArgumentException("클라이언트를 찾을 수 없습니다: " + clientId);
        }

        ClientSecretItem newSecret = ClientSecretItem.builder()
                .keyId(keyId)
                .secretRefId(secretRefId)
                .status(ClientSecretItem.SecretStatus.ACTIVE)
                .issuedAt(Instant.now())
                .build();

        client.addSecret(newSecret);
        secretVault.put(secretRefId, plainValue);

        log.info("Issued new secret for client [{}]: keyId={}, secretRefId={}", clientId, keyId, secretRefId);
        return newSecret;
    }

    /**
     * 구 시크릿 비활성화 (더 이상 사용되지 않음이 확인된 후 호출)
     */
    public boolean disableSecret(String clientId, String keyId) {
        ClientSystemInfo client = findClient(clientId);
        if (client == null) {
            return false;
        }
        boolean disabled = client.disableSecret(keyId);
        if (disabled) {
            log.info("Disabled old secret for client [{}]: keyId={}", clientId, keyId);
        }
        return disabled;
    }

    /**
     * 클라이언트의 시크릿 목록 및 사용 이력 조회
     */
    public List<ClientSecretItem> getClientSecrets(String clientId) {
        ClientSystemInfo client = findClient(clientId);
        return client != null ? client.getSecrets() : List.of();
    }

    /**
     * 시크릿 저장소에서 값 조회 (Daram 연동 및 로컬 fallback)
     */
    public String resolveVaultSecret(String secretRefId) {
        return secretVault.get(secretRefId);
    }
}
