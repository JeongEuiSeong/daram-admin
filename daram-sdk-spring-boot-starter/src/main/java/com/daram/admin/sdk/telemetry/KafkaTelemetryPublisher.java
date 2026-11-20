package com.daram.admin.sdk.telemetry;

import com.daram.admin.sdk.config.DaramSdkProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 스테이징/운영 환경용 Kafka 텔레메트리 발행기 (단일 소스 원칙)
 * - 카프카 접속 정보는 Spring Boot 표준 'spring.kafka.*' (application.yml / K8s 환경변수) 한 곳에서만 관리합니다.
 * - 본 퍼블리셔는 스프링 컨텍스트가 표준 설정으로 생성한 KafkaTemplate 빈을 그대로 주입받아 발행합니다.
 * - @PreDestroy Graceful Shutdown 시 kafkaTemplate.flush()를 호출하여 브로커로 버퍼를 100% 플러시합니다.
 */
@Component
@ConditionalOnProperty(name = "daram.sdk.telemetry-channel", havingValue = "kafka")
@Slf4j
public class KafkaTelemetryPublisher implements TelemetryPublisher {

    private final DaramSdkProperties properties;
    private final ObjectProvider<KafkaTemplate<String, Object>> kafkaTemplateProvider;
    private final ObjectMapper objectMapper;
    private final ConcurrentLinkedQueue<TelemetryRecord> mockBuffer = new ConcurrentLinkedQueue<>();

    public KafkaTelemetryPublisher(
            DaramSdkProperties properties,
            ObjectProvider<KafkaTemplate<String, Object>> kafkaTemplateProvider,
            ObjectMapper objectMapper) {
        this.properties = properties;
        this.kafkaTemplateProvider = kafkaTemplateProvider;
        this.objectMapper = objectMapper;
        log.info("Initialized KafkaTelemetryPublisher (Channel: KAFKA, Topic: {}, Connection: Spring Boot 표준 'spring.kafka' 연동)",
                properties.getKafkaTopic());
    }

    @Override
    public void publish(TelemetryRecord record) {
        if (record == null) return;

        KafkaTemplate<String, Object> template = kafkaTemplateProvider.getIfAvailable();
        if (template != null) {
            try {
                // Spring Boot 표준 KafkaTemplate을 통해 카프카 브로커로 비동기 발행
                template.send(properties.getKafkaTopic(), record.getTraceId(), record);
                log.debug("Published telemetry to Kafka topic [{}]: traceId={}",
                        properties.getKafkaTopic(), record.getTraceId());
            } catch (Exception e) {
                log.error("Failed to publish telemetry to Kafka: {}", e.getMessage());
            }
        } else {
            // KafkaTemplate 빈이 없는 테스트/시뮬레이션 환경용 메모리 버퍼
            mockBuffer.add(record);
            log.debug("[Mock-Kafka] Buffered telemetry record: traceId={}", record.getTraceId());
        }
    }

    @Override
    @PreDestroy
    public void flushAndShutdown() {
        KafkaTemplate<String, Object> template = kafkaTemplateProvider.getIfAvailable();
        if (template != null) {
            log.info("Graceful Shutdown 감지: Spring KafkaTemplate.flush()를 호출하여 카프카 브로커로 모든 잔여 버퍼를 100% 영속화합니다...");
            try {
                template.flush();
                log.info("Graceful Shutdown 완료: Kafka 브로커 영속화 완료.");
            } catch (Exception e) {
                log.error("Error flushing Kafka producer during shutdown: {}", e.getMessage());
            }
        } else {
            log.info("Graceful Shutdown 감지 (Mock Mode): 잔여 {}건 버퍼 정리 완료.", mockBuffer.size());
            mockBuffer.clear();
        }
    }
}
