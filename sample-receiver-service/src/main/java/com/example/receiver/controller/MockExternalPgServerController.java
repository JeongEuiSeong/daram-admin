package com.example.receiver.controller;

import com.example.receiver.dto.outbound.PgChargeRequest;
import com.example.receiver.dto.outbound.PgChargeResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.UUID;

/**
 * 가상 외부 결제 PG사 API 서버 (Mock External Partner Server)
 * - Daram SDK가 전송한 요청 헤더(X-API-KEY, X-Brand, 멱등키 등)를 수신하여 검증하고 승인 응답을 반환합니다.
 */
@RestController
@RequestMapping("/mock-pg")
@Slf4j
public class MockExternalPgServerController {

    @PostMapping("/v1/payments/charge")
    public ResponseEntity<PgChargeResponse> mockCharge(
            @RequestHeader(name = "X-API-KEY", required = false) String apiKey,
            @RequestHeader(name = "X-Brand", required = false) String brand,
            @RequestHeader(name = "X-Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(name = "X-Partner-Id", required = false) String partnerId,
            @RequestBody PgChargeRequest request) {

        log.info("[Mock External PG] Received charge request:");
        log.info("  - Injected X-API-KEY: {}", apiKey);
        log.info("  - Injected X-Brand: {}", brand);
        log.info("  - Injected X-Idempotency-Key: {}", idempotencyKey);
        log.info("  - Injected X-Partner-Id: {}", partnerId);
        log.info("  - Order: {}, Amount: {}", request.getOrderId(), request.getAmount());

        // Daram SDK가 헤더에 API Key를 정상 주입했는지 검증
        if (apiKey == null || apiKey.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(PgChargeResponse.builder()
                            .status("REJECTED")
                            .message("외부 PG사 인증 실패: X-API-KEY 헤더가 누락되었습니다.")
                            .build());
        }

        // 정상 승인 응답 생성 (수신된 X-Brand 포함)
        PgChargeResponse response = PgChargeResponse.builder()
                .paymentId("PG_PAY_" + UUID.randomUUID().toString().substring(0, 8))
                .status("APPROVED")
                .approvedAmount(request.getAmount())
                .approvedAt(Instant.now())
                .receivedApiKey(apiKey)                   // 실제 주입된 키 값 반환 (검증용)
                .receivedBrand(brand)                     // 실제 전달된 커스텀 헤더 X-Brand 값 반환
                .receivedIdempotencyKey(idempotencyKey)   // 멱등키 반환
                .message("외부 PG사 결제 승인 완료")
                .build();

        return ResponseEntity.ok(response);
    }
}
