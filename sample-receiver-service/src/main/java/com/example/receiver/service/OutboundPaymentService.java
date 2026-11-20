package com.example.receiver.service;

import com.daram.admin.sdk.client.PartnerApiClient;
import com.example.receiver.dto.outbound.PgChargeRequest;
import com.example.receiver.dto.outbound.PgChargeResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class OutboundPaymentService {

    private final PartnerApiClient partnerApiClient;

    /**
     * 외부 PG사 결제 승인 API 호출 (Outbound API Call)
     * - X-Brand 등 런타임 커스텀 헤더를 동적으로 추가하여 호출할 수 있습니다.
     */
    public PgChargeResponse requestCharge(PgChargeRequest request, String brand) {
        log.info("Sending outbound payment request for order: {}, amount: {}, brand: {}",
                request.getOrderId(), request.getAmount(), brand);

        // 런타임 커스텀 헤더 구성 (예: X-Brand)
        Map<String, String> extraHeaders = new HashMap<>();
        if (brand != null && !brand.isBlank()) {
            extraHeaders.put("X-Brand", brand);
        }

        // PartnerApiClient.postWithHeaders(apiId, extraHeaders, requestBody, responseClass)
        PgChargeResponse response = partnerApiClient.postWithHeaders(
                "charge",                    // Daram 관리 콘솔에 등록된 API ID
                extraHeaders,                // 런타임 커스텀 헤더 (X-Brand 등)
                request,                     // Request Body
                PgChargeResponse.class       // Response Type
        );

        log.info("Received outbound payment response: paymentId={}, status={}, receivedBrand={}",
                response.getPaymentId(), response.getStatus(), response.getReceivedBrand());

        return response;
    }
}
