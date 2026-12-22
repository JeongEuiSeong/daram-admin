package com.daram.admin.management.security.policy;

import com.daram.admin.management.domain.UserEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class DormancyPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-20T00:00:00Z");

    @Test
    @DisplayName("한 번도 로그인하지 않았으면 생성일부터 센다")
    void neverLoggedInCountsFromCreation() {
        UserEntity user = UserEntity.builder().createdAt(NOW.minus(Duration.ofDays(90))).lastLoginAt(null).build();
        assertThat(DormancyPolicy.isPastDormancy(user, NOW)).isTrue();
    }

    @Test
    @DisplayName("최고 관리자가 해제한 시각부터 휴면 시계를 다시 센다")
    void reactivationResetsClock() {
        UserEntity user = UserEntity.builder()
                .createdAt(NOW.minus(Duration.ofDays(400)))
                .lastLoginAt(NOW.minus(Duration.ofDays(200)))
                .reactivatedAt(NOW.minus(Duration.ofDays(10)))
                .build();
        assertThat(DormancyPolicy.isPastDormancy(user, NOW)).isFalse();
    }

    @Test
    @DisplayName("90일에서 1시간 모자라면 휴면이 아니다")
    void justUnder90DaysIsActive() {
        UserEntity user = UserEntity.builder()
                .createdAt(NOW.minus(Duration.ofDays(300)))
                .lastLoginAt(NOW.minus(Duration.ofDays(89)).minus(Duration.ofHours(23)))
                .build();
        assertThat(DormancyPolicy.isPastDormancy(user, NOW)).isFalse();
    }
}
