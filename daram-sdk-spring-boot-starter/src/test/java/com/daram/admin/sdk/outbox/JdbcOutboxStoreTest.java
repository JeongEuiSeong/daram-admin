package com.daram.admin.sdk.outbox;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcOutboxStoreTest {

    private DataSource dataSource;
    private JdbcTemplate jdbcTemplate;
    private DataSourceTransactionManager transactionManager;
    private JdbcOutboxStore outboxStore;

    @BeforeEach
    void setUp() {
        dataSource = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        jdbcTemplate = new JdbcTemplate(dataSource);
        transactionManager = new DataSourceTransactionManager(dataSource);
        outboxStore = new JdbcOutboxStore(jdbcTemplate, "daram_outbox_events_test");
    }

    @Test
    @DisplayName("이벤트 저장 및 ID 단건 조회 정상 동작")
    void shouldSaveAndFindById() {
        DaramOutboxEvent event = DaramOutboxEvent.builder()
                .eventId("evt-001")
                .eventType("order.created")
                .aggregateType("Order")
                .aggregateId("ORD-100")
                .payloadJson("{\"amount\": 10000}")
                .destinationTopic("order-events")
                .status(DaramOutboxEvent.OutboxStatus.PENDING)
                .retryCount(0)
                .createdAt(Instant.now())
                .build();

        outboxStore.save(event);

        Optional<DaramOutboxEvent> found = outboxStore.findById("evt-001");
        assertThat(found).isPresent();
        assertThat(found.get().getEventType()).isEqualTo("order.created");
        assertThat(found.get().getAggregateId()).isEqualTo("ORD-100");
        assertThat(found.get().getStatus()).isEqualTo(DaramOutboxEvent.OutboxStatus.PENDING);
    }

    @Test
    @DisplayName("미발행(PENDING) 이벤트 목록 조회 및 발행(PUBLISHED) 마킹")
    void shouldFindPendingAndMarkPublished() {
        for (int i = 1; i <= 3; i++) {
            DaramOutboxEvent event = DaramOutboxEvent.builder()
                    .eventId("evt-00" + i)
                    .eventType("payment.approved")
                    .aggregateId("PAY-" + i)
                    .payloadJson("{}")
                    .status(DaramOutboxEvent.OutboxStatus.PENDING)
                    .createdAt(Instant.now().plusMillis(i * 10))
                    .build();
            outboxStore.save(event);
        }

        List<DaramOutboxEvent> pending = outboxStore.findPendingEvents(2);
        assertThat(pending).hasSize(2);
        assertThat(pending.get(0).getEventId()).isEqualTo("evt-001");

        // 발행 완료 마킹
        outboxStore.markPublished("evt-001");

        Optional<DaramOutboxEvent> updated = outboxStore.findById("evt-001");
        assertThat(updated).isPresent();
        assertThat(updated.get().getStatus()).isEqualTo(DaramOutboxEvent.OutboxStatus.PUBLISHED);
        assertThat(updated.get().getPublishedAt()).isNotNull();

        // 다시 PENDING 조회 시 001 제외 확인
        List<DaramOutboxEvent> remaining = outboxStore.findPendingEvents(10);
        assertThat(remaining).hasSize(2);
        assertThat(remaining.stream().map(DaramOutboxEvent::getEventId))
                .containsExactly("evt-002", "evt-003");
    }

    @Test
    @DisplayName("재시도 실패 카운트 증가 및 최대 재시도 초과 시 FAILED 전이, 그리고 수동 재시도 리셋")
    void shouldHandleFailureAndRetryReset() {
        DaramOutboxEvent event = DaramOutboxEvent.builder()
                .eventId("evt-fail-1")
                .eventType("delivery.dispatched")
                .status(DaramOutboxEvent.OutboxStatus.PENDING)
                .retryCount(0)
                .build();
        outboxStore.save(event);

        // 1회 실패
        outboxStore.markFailed("evt-fail-1", "Kafka broker timeout 1", 3);
        DaramOutboxEvent check1 = outboxStore.findById("evt-fail-1").orElseThrow();
        assertThat(check1.getRetryCount()).isEqualTo(1);
        assertThat(check1.getStatus()).isEqualTo(DaramOutboxEvent.OutboxStatus.PENDING);

        // 2회 실패
        outboxStore.markFailed("evt-fail-1", "Kafka broker timeout 2", 3);
        // 3회 실패 -> MAX 도달하여 FAILED로 전이
        outboxStore.markFailed("evt-fail-1", "Kafka broker timeout 3", 3);

        DaramOutboxEvent failed = outboxStore.findById("evt-fail-1").orElseThrow();
        assertThat(failed.getRetryCount()).isEqualTo(3);
        assertThat(failed.getStatus()).isEqualTo(DaramOutboxEvent.OutboxStatus.FAILED);
        assertThat(failed.getLastErrorMessage()).isEqualTo("Kafka broker timeout 3");

        // FAILED 이벤트 조회
        List<DaramOutboxEvent> failedList = outboxStore.findFailedEvents(10);
        assertThat(failedList).hasSize(1);

        // 관리자에 의한 수동 재시도(Retry) 리셋
        boolean retried = outboxStore.retryFailedEvent("evt-fail-1");
        assertThat(retried).isTrue();

        DaramOutboxEvent reset = outboxStore.findById("evt-fail-1").orElseThrow();
        assertThat(reset.getStatus()).isEqualTo(DaramOutboxEvent.OutboxStatus.PENDING);
        assertThat(reset.getRetryCount()).isEqualTo(0);
        assertThat(reset.getLastErrorMessage()).isNull();
    }

    @Test
    @DisplayName("★ 트랜잭션 원자성 검증: 트랜잭션 롤백 시 아웃박스 이벤트도 함께 롤백되어야 한다")
    void shouldRollbackOutboxEventWhenTransactionRollsBack() {
        DefaultTransactionDefinition def = new DefaultTransactionDefinition();
        TransactionStatus status = transactionManager.getTransaction(def);

        try {
            DaramOutboxEvent event = DaramOutboxEvent.builder()
                    .eventId("evt-tx-rollback")
                    .eventType("order.created")
                    .aggregateId("ORD-999")
                    .payloadJson("{\"amount\": 50000}")
                    .status(DaramOutboxEvent.OutboxStatus.PENDING)
                    .build();

            outboxStore.save(event);

            // 트랜잭션 내에서는 조회가 가능함
            assertThat(outboxStore.findById("evt-tx-rollback")).isPresent();

            // 비즈니스 예외 발생으로 인한 롤백 시뮬레이션
            throw new RuntimeException("비즈니스 처리 중 결제 유효성 검증 실패!");
        } catch (RuntimeException ex) {
            transactionManager.rollback(status);
        }

        // 롤백 완료 후: 아웃박스 테이블에 레코드가 존재하지 않아야 함! (원자성 보장)
        Optional<DaramOutboxEvent> afterRollback = outboxStore.findById("evt-tx-rollback");
        assertThat(afterRollback).isEmpty();
    }
}
