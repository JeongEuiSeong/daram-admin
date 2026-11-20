package com.daram.admin.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MaskingUtilTest {

    @Test
    @DisplayName("1단계 필드명 검사와 2단계 포맷패턴 검사가 복합 적용되어야 한다")
    void testHybridMasking() {
        String jsonInput = """
            {
              "orderId": "ORD-20261119-001",
              "userPassword": "superSecretPassword123!",
              "cvv": "789",
              "cardNumber": "5365-1234-5678-9876",
              "phoneNumber": "010-1234-5678",
              "email": "customer@daramcorp.com",
              "security": {
                "apiKey": "ak_live_xyz9999",
                "pinCode": "1234"
              }
            }
            """;

        String masked = MaskingUtil.maskAll(jsonInput);

        System.out.println("=== Masked Result ===");
        System.out.println(masked);

        // 1. 필드명 검사 결과 (password, cvv, apiKey, pinCode)
        assertThat(masked).doesNotContain("superSecretPassword123!");
        assertThat(masked).contains("\"userPassword\":\"********\"");
        assertThat(masked).contains("\"cvv\":\"********\"");
        assertThat(masked).contains("\"apiKey\":\"********\"");
        assertThat(masked).contains("\"pinCode\":\"********\"");

        // 2. 포맷 패턴 검사 결과 (카드번호, 전화번호, 이메일)
        assertThat(masked).doesNotContain("5365-1234-5678-9876");
        assertThat(masked).contains("5365-****-****-9876");
        assertThat(masked).doesNotContain("010-1234-5678");
        assertThat(masked).contains("010-****-5678");
        assertThat(masked).doesNotContain("customer@daramcorp.com");
        assertThat(masked).contains("cu****@daramcorp.com");

        // 3. 민감하지 않은 필드는 그대로 유지
        assertThat(masked).contains("ORD-20261119-001");
    }
}
