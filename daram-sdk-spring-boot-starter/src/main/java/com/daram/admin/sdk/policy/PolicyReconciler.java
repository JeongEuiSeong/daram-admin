package com.daram.admin.sdk.policy;

import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.daram.admin.sdk.config.boundary.BoundaryResult;
import com.daram.admin.sdk.config.boundary.ConfigBoundaryVerifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

/**
 * 코드에 선언된 정책과 스냅샷을 대조해 기동 요약과 변화(사라짐/복구)를 로그로 남긴다.
 * 로그에는 정책 키만 포함하고 값은 절대 포함하지 않는다.
 */
@Slf4j
public class PolicyReconciler {

    private final SystemPolicyClient policyClient;
    private final ConfigBoundaryVerifier boundaryVerifier;
    private final LocalSnapshotStore snapshotStore;

    /** 직전 missing 집합 (생성 시점 기준선으로 초기화). 갱신은 sync 스레드, 기동 요약은 main 스레드. */
    private volatile Set<String> previousMissing;

    public PolicyReconciler(SystemPolicyClient policyClient, ConfigBoundaryVerifier boundaryVerifier,
                            LocalSnapshotStore snapshotStore) {
        this.policyClient = policyClient;
        this.boundaryVerifier = boundaryVerifier;
        this.snapshotStore = snapshotStore;
        this.previousMissing = new TreeSet<>(policyClient.report().missingInSnapshot());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logStartupSummary() {
        PolicyReport report = policyClient.report();
        BoundaryResult boundary = boundaryVerifier.getLastResult();
        log.info("[Daram 설정] boundary={} deployed={} violations={} snapshotVersion={} declared={} fallback={} missing={}",
                boundary != null ? boundary.mode() : "unknown",
                boundary != null && boundary.deployed(),
                boundary != null ? boundary.violations().size() : 0,
                report.snapshotVersion() != null ? report.snapshotVersion() : "none",
                report.declaredKeys().size(),
                report.usingFallback(),
                report.missingInSnapshot());
        if (!report.missingInSnapshot().isEmpty()) {
            log.warn("[Daram 정책] 스냅샷에 없는 선언 정책: {}", report.missingInSnapshot());
        }
        previousMissing = new TreeSet<>(report.missingInSnapshot());
    }

    public synchronized void onSnapshotUpdated(ConfigurationSnapshot snapshot) {
        Set<String> current = new TreeSet<>(policyClient.report().missingInSnapshot());
        Set<String> previous = previousMissing;
        previousMissing = current;
        List<String> newlyMissing = new ArrayList<>(current);
        newlyMissing.removeAll(previous);
        List<String> recovered = new ArrayList<>(previous);
        recovered.removeAll(current);
        if (!newlyMissing.isEmpty()) {
            log.warn("[Daram 정책] 스냅샷에서 사라진 선언 정책: {}", newlyMissing);
        }
        if (!recovered.isEmpty()) {
            log.info("[Daram 정책] 선언 정책 복구: {}", recovered);
        }
    }
}
