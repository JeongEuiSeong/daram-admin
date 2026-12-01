package com.daram.admin.management.repository;

import com.daram.admin.common.model.BatchLockResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * 중앙 DB(batch_distributed_locks) 기반 분산 락 저장소
 * - 다중 워커 인스턴스 환경에서 동일 배치 잡의 중복 실행을 원자적으로 차단합니다.
 * - TTL 만료 시간(locked_until)을 두어 워커 비정상 종료 시 데드락을 방지합니다.
 */
@Repository
@RequiredArgsConstructor
@Slf4j
public class BatchDistributedLockRepository {

    private final JdbcTemplate jdbcTemplate;

    public BatchLockResponse tryAcquire(String lockKey, String instanceId, long ttlSeconds) {
        Instant now = Instant.now();
        Instant until = now.plusSeconds(Math.max(ttlSeconds, 10L));
        Timestamp nowTs = Timestamp.from(now);
        Timestamp untilTs = Timestamp.from(until);

        // 1. 본인 락 연장이거나 TTL이 이미 만료된 락 탈취(atomic update)
        int updated = jdbcTemplate.update(
                "UPDATE batch_distributed_locks " +
                "SET owner_instance_id = ?, locked_at = ?, locked_until = ? " +
                "WHERE lock_key = ? AND (owner_instance_id = ? OR locked_until < ?)",
                instanceId, nowTs, untilTs, lockKey, instanceId, nowTs
        );
        if (updated > 0) {
            return BatchLockResponse.builder()
                    .acquired(true)
                    .lockKey(lockKey)
                    .ownerInstanceId(instanceId)
                    .build();
        }

        // 2. 락 레코드가 없으면 신규 INSERT 시도 (PK 경합 시 1개 인스턴스만 성공)
        try {
            jdbcTemplate.update(
                    "INSERT INTO batch_distributed_locks (lock_key, owner_instance_id, locked_at, locked_until) " +
                    "VALUES (?, ?, ?, ?)",
                    lockKey, instanceId, nowTs, untilTs
            );
            return BatchLockResponse.builder()
                    .acquired(true)
                    .lockKey(lockKey)
                    .ownerInstanceId(instanceId)
                    .build();
        } catch (DataIntegrityViolationException e) {
            String currentOwner = findCurrentOwner(lockKey);
            log.debug("[Batch Lock Contention] lockKey={}, requester={}, currentOwner={}",
                    lockKey, instanceId, currentOwner);
            return BatchLockResponse.builder()
                    .acquired(false)
                    .lockKey(lockKey)
                    .ownerInstanceId(currentOwner)
                    .build();
        }
    }

    public boolean release(String lockKey, String instanceId) {
        int deleted = jdbcTemplate.update(
                "DELETE FROM batch_distributed_locks WHERE lock_key = ? AND owner_instance_id = ?",
                lockKey, instanceId
        );
        return deleted > 0;
    }

    public String findCurrentOwner(String lockKey) {
        List<String> owners = jdbcTemplate.query(
                "SELECT owner_instance_id FROM batch_distributed_locks WHERE lock_key = ? AND locked_until >= ?",
                (rs, rowNum) -> rs.getString("owner_instance_id"),
                lockKey, Timestamp.from(Instant.now())
        );
        return owners.isEmpty() ? null : owners.get(0);
    }

    public int purgeExpiredLocks() {
        return jdbcTemplate.update(
                "DELETE FROM batch_distributed_locks WHERE locked_until < ?",
                Timestamp.from(Instant.now())
        );
    }
}
