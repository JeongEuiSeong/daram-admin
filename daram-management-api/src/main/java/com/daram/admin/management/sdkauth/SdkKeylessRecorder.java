package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/** 키 없이 들어온 SDK 요청을 (project, env, instance, pathGroup) 단위로 upsert 한다. 같은 키는 1분에 1회만 DB 에 쓴다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class SdkKeylessRecorder {

    private static final Duration INTERVAL = Duration.ofMinutes(1);
    private static final int MAX_ENTRIES = 10_000;

    private final SdkKeylessRequestRepository repository;
    private final Clock clock;
    private final ConcurrentHashMap<String, Instant> lastWritten = new ConcurrentHashMap<>();

    public void record(String projectKey, EnvironmentType envType, String instanceId, String pathGroup) {
        if (projectKey == null || projectKey.isBlank() || "unknown".equals(projectKey)
                || envType == null || pathGroup == null) {
            return;
        }
        String instance = instanceId == null ? "" : instanceId;
        Instant now = Instant.now(clock);
        if (!claim(projectKey + "|" + envType + "|" + instance + "|" + pathGroup, now)) {
            return;
        }
        try {
            try {
                bump(projectKey, envType, instance, pathGroup, now);
            } catch (DataIntegrityViolationException race) {
                // 동시 최초 삽입 경합: 상대가 먼저 넣었으므로 갱신으로 재시도한다.
                bump(projectKey, envType, instance, pathGroup, now);
            }
        } catch (RuntimeException e) {
            // 관측용 기록 실패가 SDK 요청을 막아서는 안 된다.
            log.warn("keyless request record failed: {}", e.getClass().getSimpleName());
        }
    }

    private boolean claim(String key, Instant now) {
        if (lastWritten.size() > MAX_ENTRIES) {
            Instant threshold = now.minus(INTERVAL);
            lastWritten.entrySet().removeIf(e -> e.getValue().isBefore(threshold));
        }
        boolean[] allowed = {false};
        lastWritten.compute(key, (k, prev) -> {
            if (prev == null || !now.isBefore(prev.plus(INTERVAL))) {
                allowed[0] = true;
                return now;
            }
            return prev;
        });
        return allowed[0];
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
