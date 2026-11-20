package com.example.receiver.dto.outbound;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PgChargeResponse {
    private String paymentId;
    private String status;
    private Long approvedAmount;
    private Instant approvedAt;
    private String receivedApiKey;          // Mock PG사에서 수신한 헤더 (Daram 키 자동주입 검증용)
    private String receivedBrand;           // Mock PG사에서 수신한 커스텀 헤더 (X-Brand)
    private String receivedIdempotencyKey;  // Mock PG사에서 수신한 멱등키
    private String message;
}
