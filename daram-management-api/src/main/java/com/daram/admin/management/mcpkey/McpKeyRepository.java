package com.daram.admin.management.mcpkey;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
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

    /** 사용자별 쓸 수 있는 키 수. 키가 없는 사용자는 결과에 없다. */
    @Query("select k.userId as userId, count(k) as keyCount from McpKeyEntity k "
            + "where k.status = com.daram.admin.management.mcpkey.McpKeyStatus.ACTIVE and k.expiresAt > :now "
            + "group by k.userId")
    List<UserKeyCount> countUsableByUser(@Param("now") Instant now);

    interface UserKeyCount {
        Long getUserId();

        long getKeyCount();
    }

    /** last_used_* 조건부 갱신. 마지막 사용이 threshold 이전(또는 없음)일 때만 쓴다. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update McpKeyEntity k set k.lastUsedAt = :now, k.lastUsedIp = :ip "
            + "where k.id = :id and (k.lastUsedAt is null or k.lastUsedAt < :threshold)")
    int touchLastUsed(@Param("id") Long id, @Param("now") Instant now, @Param("ip") String ip,
                      @Param("threshold") Instant threshold);
}
