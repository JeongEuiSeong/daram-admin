package com.daram.admin.sdk.config;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.sdk.config.boundary.ConfigBoundaryMode;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "daram.sdk")
public class DaramSdkProperties {
    private boolean enabled = true;
    private String projectKey = "sample-service";
    private EnvironmentType envType = EnvironmentType.DEV;
    private String managementUrl = "http://localhost:8080";
    private String localCacheDir = System.getProperty("user.home") + "/.daram";
    private long syncIntervalMs = 5000L; // 5초 주기 폴링
    private long heartbeatIntervalMs = 15000L; // 15초 주기 하트비트
    private int telemetryBatchSize = 50;
    private long telemetryFlushIntervalMs = 3000L;
    /** 관리 서버가 응답하지 못할 때 메모리에 보관할 사용 기록 최대 건수. 넘치면 가장 오래된 것부터 버린다. */
    private int telemetryBufferMax = 10_000;
    private String telemetryChannel = "http"; // "http" (로컬/기본값) 또는 "kafka" (운영용)
    private String kafkaTopic = "daram-telemetry-events";
    /** 관리 서버 SDK 클라이언트 키 (X-Daram-Client-Key). 로그/toString 에 노출 금지. */
    @ToString.Exclude
    private String clientKey;
    private BatchProperties batch = new BatchProperties();
    /** 설정 경계 검사 (env {@code DARAM_SDK_CONFIG_BOUNDARY_MODE}, {@code DARAM_SDK_CONFIG_BOUNDARY_DEPLOYED}) */
    private ConfigBoundary configBoundary = new ConfigBoundary();

    @Data
    public static class ConfigBoundary {
        /** OFF | WARN | STRICT */
        private ConfigBoundaryMode mode = ConfigBoundaryMode.WARN;
        /** 배포 환경 여부 강제 지정. null 이면 KUBERNETES_SERVICE_HOST 환경 변수 존재로 판별. */
        private Boolean deployed = null;
    }

    @Data
    public static class BatchProperties {
        private boolean enabled = true;
        private long syncIntervalMs = 5000L;
        private long commandPollIntervalMs = 3000L;
        private long lockTtlSeconds = 300L;
        /**
         * 실행 중 하트비트 주기: 분산 락 TTL 연장 + 진행률(RUNNING) 보고.
         * lockTtlSeconds 보다 충분히 짧아야 장시간 실행 중 락이 만료되지 않는다.
         */
        private long heartbeatIntervalMs = 60000L;
        /**
         * 전송에 실패해 재전송을 기다리는 실행 결과 보고의 최대 실행 수(실행마다 최신 상태 1건만 보관).
         * 넘치면 진행 중(RUNNING) 보고부터 버리고, 종료 보고는 최대한 남긴다.
         */
        private int pendingReportMax = 500;
    }
}
