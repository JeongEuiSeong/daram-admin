package com.daram.admin.sdk.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class DaramOutboxPublisherTest {

    private MemoryOutboxStore store;
    private DaramOutboxPublisher publisher;
    private TestDispatcher testDispatcher;

    @BeforeEach
    void setUp() {
        store = new MemoryOutboxStore();
        testDispatcher = new TestDispatcher();
        ObjectMapper objectMapper = new ObjectMapper();
        publisher = new DaramOutboxPublisher(store, testDispatcher, objectMapper);
    }

    @Test
    @DisplayName("아웃박스 정상 발행 - PENDING 상태로 적재 후 디스패처를 통해 PUBLISHED 완료")
    void publishOutboxEventSuccessfully() throws Exception {
        Map<String, Object> payload = Map.of("orderId", "ORD-1234", "amount", 35000);

        DaramOutboxEvent event = publisher.publish(
                "ORDER_COMPLETED", "Order", "ORD-1234", payload, "order-events");

        assertThat(event).isNotNull();
        assertThat(event.getEventType()).isEqualTo("ORDER_COMPLETED");
        assertThat(event.getDestinationTopic()).isEqualTo("order-events");

        // 비동기 디스패치 완료 대기 (최대 1초)
        for (int i = 0; i < 20; i++) {
            if (testDispatcher.getDispatchedCount() >= 1) break;
            Thread.sleep(50);
        }

        List<DaramOutboxEvent> pending = store.findPendingEvents(10);
        assertThat(pending).isEmpty(); // 완료되었으므로 pending이 없어야 함
        assertThat(testDispatcher.getDispatchedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("아웃박스 복구 스케줄러 - 미전송 PENDING 메시지를 탐색하여 100% 재발송 완료")
    void outboxRelayRecoversPendingEvents() {
        // PENDING 상태 이벤트 3건 수동 저장
        for (int i = 1; i <= 3; i++) {
            store.save(DaramOutboxEvent.builder()
                    .eventId("evt-test-" + i)
                    .eventType("PAYMENT_APPROVED")
                    .aggregateType("Payment")
                    .aggregateId("PAY-" + i)
                    .destinationTopic("payment-topic")
                    .status(DaramOutboxEvent.OutboxStatus.PENDING)
                    .build());
        }

        assertThat(store.findPendingEvents(10)).hasSize(3);

        // 스케줄러 실행
        OutboxRelayScheduler scheduler = new OutboxRelayScheduler(store, testDispatcher);
        scheduler.relayPendingEvents();

        // 3건 모두 발행 완료되어 pending이 0건이어야 함
        assertThat(store.findPendingEvents(10)).isEmpty();
        assertThat(testDispatcher.getDispatchedCount()).isEqualTo(3);
    }

    private static class TestDispatcher implements OutboxMessageDispatcher {
        private final AtomicInteger dispatchedCount = new AtomicInteger(0);

        @Override
        public void dispatch(DaramOutboxEvent event) throws Exception {
            dispatchedCount.incrementAndGet();
        }

        public int getDispatchedCount() {
            return dispatchedCount.get();
        }
    }
}
