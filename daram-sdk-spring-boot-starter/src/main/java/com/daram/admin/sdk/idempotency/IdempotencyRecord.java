package com.daram.admin.sdk.idempotency;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IdempotencyRecord {
    private String key;
    private IdempotencyStatus status;
    private Instant createdAt;
    private Instant expiresAt;
    private String cachedResponseJson;
    private String responseTypeClassName;

    public boolean isExpired() {
        return expiresAt != null && Instant.now().isAfter(expiresAt);
    }
}
