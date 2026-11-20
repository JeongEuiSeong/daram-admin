package com.example.receiver.auth;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ClientSecretItem {
    private String keyId;          // 키 식별자 (예: key-v1, key-v2)
    private String secretRefId;    // Daram 시크릿 참조 ID (sec-xxxx)
    @Builder.Default
    private SecretStatus status = SecretStatus.ACTIVE; // ACTIVE, DISABLED
    @Builder.Default
    private Instant issuedAt = Instant.now();
    private Instant lastUsedAt;    // 마지막 사용 일시 (트래픽 모니터링용)

    public enum SecretStatus {
        ACTIVE,     // 활성 (정상 검증 대상)
        DISABLED    // 비활성화 (차단)
    }

    public boolean isActive() {
        return this.status == SecretStatus.ACTIVE;
    }
}
