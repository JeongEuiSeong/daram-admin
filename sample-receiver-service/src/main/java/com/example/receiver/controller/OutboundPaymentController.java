package com.example.receiver.controller;

import com.example.receiver.dto.outbound.PgChargeRequest;
import com.example.receiver.dto.outbound.PgChargeResponse;
import com.example.receiver.service.OutboundPaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/outbound/payments")
@RequiredArgsConstructor
@Slf4j
public class OutboundPaymentController {

    private final OutboundPaymentService paymentService;

    /**
     * 외부 결제 PG사 API 호출 테스트 엔드포인트 (Outbound Call Trigger)
     * - X-Brand 커스텀 헤더를 전달받아 외부 PG사로 전달합니다.
     */
    @PostMapping("/charge")
    public ResponseEntity<PgChargeResponse> triggerCharge(
            @RequestHeader(name = "X-Brand", required = false, defaultValue = "GENESIS") String brand,
            @RequestBody(required = false) PgChargeRequest request) {

        if (request == null) {
            request = PgChargeRequest.builder()
                    .orderId("ORD-" + UUID.randomUUID().toString().substring(0, 8))
                    .amount(55000L)
                    .cardNumber("9411-****-****-1234")
                    .currency("KRW")
                    .build();
        }

        PgChargeResponse response = paymentService.requestCharge(request, brand);
        return ResponseEntity.ok(response);
    }
}
