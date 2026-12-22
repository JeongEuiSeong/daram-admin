package com.daram.admin.management.security.policy;

import com.daram.admin.management.domain.UserEntity;

import java.time.Duration;
import java.time.Instant;

/** 휴면 판정 규칙. 로그인과 MCP 키 인증이 같은 기준을 쓴다. */
public final class DormancyPolicy {

    /** 휴면 전환 기준 (마지막 로그인, 없으면 계정 생성일부터) */
    public static final Duration DORMANT_AFTER = Duration.ofDays(90);

    private DormancyPolicy() {
    }

    /**
     * 기준 시각은 lastLoginAt(없으면 createdAt)과 reactivatedAt 중 늦은 쪽이며,
     * 거기서 90일 이상 지났으면 true다.
     */
    public static boolean isPastDormancy(UserEntity user, Instant now) {
        Instant lastActivity = user.getLastLoginAt() != null ? user.getLastLoginAt() : user.getCreatedAt();
        if (user.getReactivatedAt() != null && (lastActivity == null || user.getReactivatedAt().isAfter(lastActivity))) {
            lastActivity = user.getReactivatedAt();
        }
        return lastActivity != null && Duration.between(lastActivity, now).compareTo(DORMANT_AFTER) >= 0;
    }
}
