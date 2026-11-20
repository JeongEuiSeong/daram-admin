package com.daram.admin.sdk.outbox;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.List;

/**
 * 아웃박스 미전송 이벤트 재시도 복구 스케줄러
 * - 네트워크 장애나 프로세스 강제 종료로 남아있는 PENDING 메시지를 주기적으로 탐색하여 재발행합니다.
 * - At-least-once Delivery (최소 1회 전송 보장)
 */
@RequiredArgsConstructor
@Slf4j
public class OutboxRelayScheduler {

    private final DaramOutboxStore outboxStore;
    private final OutboxMessageDispatcher dispatcher;
    private static final int BATCH_SIZE = 50;
    private static final int MAX_RETRIES = 5;

    @Scheduled(fixedDelayString = "${daram.sdk.outbox.relay-interval-ms:5000}")
    public void relayPendingEvents() {
        List<DaramOutboxEvent> pending = outboxStore.findPendingEvents(BATCH_SIZE);
        if (pending.isEmpty()) {
            return;
        }

        log.info("[Outbox Relay] Found {} pending events to recover and publish...", pending.size());
        for (DaramOutboxEvent event : pending) {
            try {
                dispatcher.dispatch(event);
                outboxStore.markPublished(event.getEventId());
            } catch (Exception e) {
                log.warn("[Outbox Relay Failed] EventId: {}, Retry: {}/{}",
                        event.getEventId(), event.getRetryCount() + 1, MAX_RETRIES);
                outboxStore.markFailed(event.getEventId(), e.getMessage(), MAX_RETRIES);
            }
        }
    }
}
