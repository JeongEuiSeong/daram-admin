package com.example.receiver.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WebhookResponse {
    private boolean success;
    private String message;
    private String traceId;
    private String usedKeyId;      // 인증에 성공한 시크릿 키 ID (무중단 로테이션 추적용)
    private Instant processedAt;
}
