package com.daram.admin.management.mcpkey;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface McpKeyRepository extends JpaRepository<McpKeyEntity, Long> {
    Optional<McpKeyEntity> findByKeyPrefix(String keyPrefix);

    List<McpKeyEntity> findByUserIdOrderByCreatedAtDesc(Long userId);

    long countByUserIdAndStatusAndExpiresAtAfter(Long userId, McpKeyStatus status, Instant now);

    long countByUserId(Long userId);
}
