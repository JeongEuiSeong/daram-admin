package com.daram.admin.management.dto;

import com.daram.admin.common.enums.EnvironmentType;

import java.time.Instant;
import java.util.List;

/** SDK 클라이언트별 정책 키 사용 현황 DTO. 정책 값은 담지 않고 키 이름만 노출한다. */
public final class PolicyUsageDto {

    private PolicyUsageDto() {
    }

    public record Response(EnvironmentType envType, Long snapshotVersion, List<ClientUsage> clients) {
    }

    public record ClientUsage(String clientName, int liveInstances, int reportingInstances,
                              List<String> declaredKeys, List<String> missingKeys, List<String> fallbackKeys,
                              Instant lastHeartbeatAt) {
    }
}
