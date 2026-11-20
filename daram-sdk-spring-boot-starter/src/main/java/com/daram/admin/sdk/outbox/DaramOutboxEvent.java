package com.daram.admin.sdk.outbox;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DaramOutboxEvent {
    private String eventId;
    private String eventType;
    private String aggregateType;
    private String aggregateId;
    private String payloadJson;
    private String destinationTopic;
    @Builder.Default
    private OutboxStatus status = OutboxStatus.PENDING;
    @Builder.Default
    private int retryCount = 0;
    private String lastErrorMessage;
    @Builder.Default
    private Instant createdAt = Instant.now();
    private Instant publishedAt;

    public enum OutboxStatus {
        PENDING,
        PUBLISHED,
        FAILED
    }
}
