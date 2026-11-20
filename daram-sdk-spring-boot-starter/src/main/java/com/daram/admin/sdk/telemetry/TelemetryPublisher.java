package com.daram.admin.sdk.telemetry;

/**
 * 텔레메트리 발행기 공통 인터페이스 (Pluggable Publisher)
 * - 로컬 환경: HttpTelemetryPublisher (카프카 없이 가벼운 HTTP 배치)
 * - 운영 환경: KafkaTelemetryPublisher (대용량 분산 큐)
 */
public interface TelemetryPublisher {

    /**
     * 비즈니스 호출 텔레메트리 발행
     */
    void publish(TelemetryRecord record);

    /**
     * Graceful Shutdown 지원: 애플리케이션 종료 시 잔여 버퍼를 100% 플러시하고 안전 종료
     */
    void flushAndShutdown();
}
