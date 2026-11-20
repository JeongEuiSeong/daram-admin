package com.daram.admin.sdk.outbox;

import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;

/**
 * Apache Kafka 기반 아웃박스 메시지 디스패처
 * - 이벤트의 destinationTopic으로 메시지를 발행하며,
 *   엔터프라이즈 컨슈머가 멱등성 검증을 할 수 있도록 헤더 메타데이터(X-Event-Id 등)를 주입합니다.
 */
@Slf4j
public class KafkaOutboxMessageDispatcher implements OutboxMessageDispatcher {

    private final KafkaTemplate<String, Object> kafkaTemplate;

    public KafkaOutboxMessageDispatcher(KafkaTemplate<String, Object> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    @Override
    public void dispatch(DaramOutboxEvent event) throws Exception {
        String topic = (event.getDestinationTopic() != null && !event.getDestinationTopic().isBlank())
                ? event.getDestinationTopic()
                : event.getEventType();

        String messageKey = (event.getAggregateId() != null && !event.getAggregateId().isBlank())
                ? event.getAggregateId()
                : event.getEventId();

        String payload = event.getPayloadJson() != null ? event.getPayloadJson() : "";

        ProducerRecord<String, Object> record = new ProducerRecord<>(topic, messageKey, payload);

        // 엔터프라이즈 헤더 주입 (컨슈머 측 Idempotent Consumer 지원)
        if (event.getEventId() != null) {
            record.headers().add(new RecordHeader("X-Event-Id", event.getEventId().getBytes(StandardCharsets.UTF_8)));
        }
        if (event.getEventType() != null) {
            record.headers().add(new RecordHeader("X-Event-Type", event.getEventType().getBytes(StandardCharsets.UTF_8)));
        }
        if (event.getAggregateType() != null) {
            record.headers().add(new RecordHeader("X-Aggregate-Type", event.getAggregateType().getBytes(StandardCharsets.UTF_8)));
        }
        if (event.getCreatedAt() != null) {
            record.headers().add(new RecordHeader("X-Created-At", event.getCreatedAt().toString().getBytes(StandardCharsets.UTF_8)));
        }

        log.info("[Kafka Outbox Dispatch] Sending event to topic '{}' (key='{}', eventId='{}')",
                topic, messageKey, event.getEventId());

        kafkaTemplate.send(record).get(); // 동기 전송 대기하여 전송 실패 시 OutboxStore가 retry 처리하도록 함
    }
}
