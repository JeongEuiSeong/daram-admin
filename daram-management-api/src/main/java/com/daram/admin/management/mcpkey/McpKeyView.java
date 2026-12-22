package com.daram.admin.management.mcpkey;

import java.time.Instant;
import java.util.Set;

/** 키 목록 한 줄. 원문과 해시는 담지 않는다. */
public record McpKeyView(Long id, String name, String prefix, Set<String> projectKeys, String status,
                         Instant createdAt, Instant expiresAt, Instant lastUsedAt, boolean expiringSoon) {
}
