package com.daram.admin.sdk.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 트랜잭셔널 아웃박스 이벤트 발행기
 * - 비즈니스 DB 트랜잭션과 원자적으로 아웃박스 테이블/스토어에 메시지를 적재합니다.
 * - 트랜잭션이 commit 완료된 직후(afterCommit)에 즉시 비동기로 외부 브로커에 발행합니다.
 * - 만약 트랜잭션이 rollback되면 아웃박스 이벤트도 함께 롤백되어 절대 잘못된 메시지가 발행되지 않습니다.
 */
@RequiredArgsConstructor
@Slf4j
public class DaramOutboxPublisher {

    private final DaramOutboxStore outboxStore;
    private final OutboxMessageDispatcher dispatcher;
    private final ObjectMapper objectMapper;
    private final ExecutorService asyncExecutor = Executors.newCachedThreadPool();

    public DaramOutboxEvent publish(String eventType, String aggregateId, Object payload) {
        return publish(eventType, "DEFAULT", aggregateId, payload, eventType);
    }

    public DaramOutboxEvent publish(String eventType, String aggregateType, String aggregateId, Object payload) {
        return publish(eventType, aggregateType, aggregateId, payload, eventType);
    }

    /**
     * 비즈니스 트랜잭션 내에서 아웃박스 이벤트 발행
     */
    public DaramOutboxEvent publish(String eventType, String aggregateType, String aggregateId, Object payload, String destinationTopic) {
        String payloadJson = null;
        if (payload != null) {
            try {
                payloadJson = payload instanceof String ? (String) payload : objectMapper.writeValueAsString(payload);
            } catch (Exception e) {
                log.error("Failed to serialize outbox payload", e);
                payloadJson = payload.toString();
            }
        }

        DaramOutboxEvent event = DaramOutboxEvent.builder()
                .eventId("evt-" + UUID.randomUUID().toString().substring(0, 12))
                .eventType(eventType)
                .aggregateType(aggregateType)
                .aggregateId(aggregateId)
                .payloadJson(payloadJson)
                .destinationTopic(destinationTopic)
                .status(DaramOutboxEvent.OutboxStatus.PENDING)
                .retryCount(0)
                .build();

        // 1. 현재 트랜잭션에 원자적으로 아웃박스 저장
        outboxStore.save(event);

        // 2. 트랜잭션 커밋 완료 후 즉시 비동기 발행 트리거
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchAsync(event);
                }
            });
        } else {
            // 트랜잭션이 없는 경우 즉시 비동기 발행
            dispatchAsync(event);
        }

        return event;
    }

    public void dispatchImmediately(DaramOutboxEvent event) {
        try {
            dispatcher.dispatch(event);
            outboxStore.markPublished(event.getEventId());
        } catch (Exception e) {
            log.warn("[Outbox Immediate Dispatch Failed] EventId: {}, Error: {}", event.getEventId(), e.getMessage());
            outboxStore.markFailed(event.getEventId(), e.getMessage(), 3);
        }
    }

    private void dispatchAsync(DaramOutboxEvent event) {
        asyncExecutor.submit(() -> dispatchImmediately(event));
    }
}
