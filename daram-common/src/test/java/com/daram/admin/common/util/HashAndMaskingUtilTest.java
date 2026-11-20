package com.daram.admin.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HashAndMaskingUtilTest {

    @Test
    @DisplayName("SHA-256 해시가 일관되게 생성되어야 한다")
    void sha256Consistency() {
        String input = "test-payload-123";
        String hash1 = HashUtil.sha256(input);
        String hash2 = HashUtil.sha256(input);

        assertThat(hash1).isNotNull();
        assertThat(hash1).isEqualTo(hash2);
    }

    @Test
    @DisplayName("동일한 FlagKey와 UserId는 동일한 버킷(0-99)을 반환해야 한다")
    void deterministicBucket() {
        String flagKey = "NEW_PAYMENT_FLOW";
        String userId = "user_98765";

        int bucket1 = HashUtil.calculateUserBucket(flagKey, userId);
        int bucket2 = HashUtil.calculateUserBucket(flagKey, userId);

        assertThat(bucket1).isBetween(0, 99);
        assertThat(bucket1).isEqualTo(bucket2);
    }

    @Test
    @DisplayName("민감 정보(주민번호, 카드번호, 전화번호, 이메일, 인증토큰)가 마스킹되어야 한다")
    void maskingVerification() {
        String text = "User info: rrn=950101-1234567, card=1234-5678-9012-3456, phone=010-1234-5678, email=test@example.com, header=Bearer eyJhbGciOi";
        String masked = MaskingUtil.maskAll(text);

        assertThat(masked).contains("950101-*******");
        assertThat(masked).contains("1234-****-****-3456");
        assertThat(masked).contains("010-****-5678");
        assertThat(masked).contains("te****@example.com");
        assertThat(masked).contains("Bearer [MASKED_TOKEN]");
    }
}
