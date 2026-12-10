package com.daram.admin.management.dto;

import com.daram.admin.common.enums.EnvironmentType;

import java.time.Instant;
import java.util.List;

/** SDK 클라이언트 관리 API DTO. 키 해시/원문은 조회용 DTO 에 존재하지 않는다. */
public final class SdkClientDto {

    private SdkClientDto() {
    }

    public record CreateRequest(EnvironmentType envType, String clientName) {
    }

    public record RotateRequest(Integer graceHours) {
    }

    /** 발급/교체 응답. rawKey 는 이 응답에서만 한 번 노출된다. */
    public record IssuedKeyResponse(Long clientId, String clientName, String keyPrefix, String rawKey) {
    }

    public record KeyInfo(String keyPrefix, String status, Instant expiresAt, Instant lastUsedAt) {
    }

    public record ClientInfo(Long id, EnvironmentType envType, String clientName, String status,
                             List<KeyInfo> keys, Instant lastUsedAt, Instant createdAt) {
    }

    public record KeylessInfo(EnvironmentType envType, String instanceId, String pathGroup,
                              Instant lastSeenAt, long hitCount) {
    }

    public record AdminListResponse(List<ClientInfo> clients, List<KeylessInfo> keyless) {
    }

    /** 멤버(VIEWER 이상) 조회용: 키 정보 없음. */
    public record MemberView(EnvironmentType envType, String clientName, String status, Instant lastUsedAt) {
    }
}
