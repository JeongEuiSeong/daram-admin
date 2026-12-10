package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * 키 없이 들어온 SDK 요청을 (project, env, instance, pathGroup) 단위로 upsert 한다. 같은 키는 1분에 1회만 DB 에 쓴다.
 * 쓰기는 호출자 트랜잭션과 분리된 REQUIRES_NEW 트랜잭션에서 수행해, 실패/경합이 호출자 트랜잭션을 오염시키지 않는다.
 */
@Component
@Slf4j
public class SdkKeylessRecorder {

    private static final int MAX_ENTRIES = 10_000;

    private final SdkKeylessRequestRepository repository;
    private final Clock clock;
    private final TransactionTemplate requiresNew;
    private final RateGate gate = new RateGate(Duration.ofMinutes(1), MAX_ENTRIES,
            "keyless recorder saturated; new sources not recorded");

    public SdkKeylessRecorder(SdkKeylessRequestRepository repository, Clock clock,
                              PlatformTransactionManager txManager) {
        this.repository = repository;
        this.clock = clock;
        this.requiresNew = new TransactionTemplate(txManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void record(String projectKey, EnvironmentType envType, String instanceId, String pathGroup) {
        if (projectKey == null || projectKey.isBlank() || "unknown".equals(projectKey)
                || envType == null || pathGroup == null) {
            return;
        }
        String instance = instanceId == null ? "" : instanceId;
        Instant now = Instant.now(clock);
        if (!gate.tryAcquire(projectKey + "|" + envType + "|" + instance + "|" + pathGroup, now)) {
            return;
        }
        try {
            try {
                requiresNew.executeWithoutResult(s -> bump(projectKey, envType, instance, pathGroup, now));
            } catch (DataIntegrityViolationException race) {
                // 동시 최초 삽입 경합: 이 트랜잭션은 롤백됐고, 새 트랜잭션에서 갱신으로 재시도한다.
                requiresNew.executeWithoutResult(s -> bump(projectKey, envType, instance, pathGroup, now));
            }
        } catch (RuntimeException e) {
            // 관측용 기록 실패가 SDK 요청을 막아서는 안 된다.
            log.warn("keyless request record failed: {}", e.getClass().getSimpleName());
        }
    }

    private void bump(String projectKey, EnvironmentType envType, String instance, String pathGroup, Instant now) {
        var existing = repository.findByProjectKeyAndEnvTypeAndInstanceIdAndPathGroup(
                projectKey, envType, instance, pathGroup);
        if (existing.isPresent()) {
            SdkKeylessRequestEntity row = existing.get();
            row.setLastSeenAt(now);
            row.setHitCount(row.getHitCount() + 1);
            repository.saveAndFlush(row);
        } else {
            repository.saveAndFlush(SdkKeylessRequestEntity.builder()
                    .projectKey(projectKey).envType(envType).instanceId(instance).pathGroup(pathGroup)
                    .firstSeenAt(now).lastSeenAt(now).hitCount(1L).build());
        }
    }
}
