package com.daram.admin.management.mcpkey;

import java.time.Instant;

/** 발급 응답에서만 한 번 노출되는 원문 키. toString 은 원문을 가린다. */
public record IssuedMcpKey(Long id, String name, String prefix, String rawKey, Instant expiresAt) {
    @Override
    public String toString() {
        return "IssuedMcpKey[id=" + id + ", name=" + name + ", prefix=" + prefix
                + ", rawKey=***, expiresAt=" + expiresAt + "]";
    }
}
