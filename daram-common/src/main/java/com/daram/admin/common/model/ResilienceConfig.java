package com.daram.admin.common.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ResilienceConfig implements Serializable {
    @Builder.Default
    private Integer connectionTimeoutMs = 3000;

    @Builder.Default
    private Integer readTimeoutMs = 5000;

    @Builder.Default
    private Integer maxRetryAttempts = 3;

    @Builder.Default
    private Long initialBackoffMs = 500L;

    @Builder.Default
    private Long maxBackoffMs = 3000L;

    @Builder.Default
    private Double backoffMultiplier = 2.0;

    @Builder.Default
    private Boolean circuitBreakerEnabled = true;

    @Builder.Default
    private Float failureRateThreshold = 50.0f;

    @Builder.Default
    private Long waitDurationInOpenStateMs = 10000L;

    @Builder.Default
    private Integer minimumNumberOfCalls = 10;

    @Builder.Default
    private Integer rateLimitRps = 100;

    @Builder.Default
    private Integer bulkheadMaxConcurrentCalls = 50;

    /**
     * 상위 설정을 하위 설정이 덮어쓰는(Override) 병합 메서드
     */
    public ResilienceConfig mergeWith(ResilienceConfig child) {
        if (child == null) {
            return this;
        }
        return ResilienceConfig.builder()
                .connectionTimeoutMs(child.getConnectionTimeoutMs() != null ? child.getConnectionTimeoutMs() : this.connectionTimeoutMs)
                .readTimeoutMs(child.getReadTimeoutMs() != null ? child.getReadTimeoutMs() : this.readTimeoutMs)
                .maxRetryAttempts(child.getMaxRetryAttempts() != null ? child.getMaxRetryAttempts() : this.maxRetryAttempts)
                .initialBackoffMs(child.getInitialBackoffMs() != null ? child.getInitialBackoffMs() : this.initialBackoffMs)
                .maxBackoffMs(child.getMaxBackoffMs() != null ? child.getMaxBackoffMs() : this.maxBackoffMs)
                .backoffMultiplier(child.getBackoffMultiplier() != null ? child.getBackoffMultiplier() : this.backoffMultiplier)
                .circuitBreakerEnabled(child.getCircuitBreakerEnabled() != null ? child.getCircuitBreakerEnabled() : this.circuitBreakerEnabled)
                .failureRateThreshold(child.getFailureRateThreshold() != null ? child.getFailureRateThreshold() : this.failureRateThreshold)
                .waitDurationInOpenStateMs(child.getWaitDurationInOpenStateMs() != null ? child.getWaitDurationInOpenStateMs() : this.waitDurationInOpenStateMs)
                .minimumNumberOfCalls(child.getMinimumNumberOfCalls() != null ? child.getMinimumNumberOfCalls() : this.minimumNumberOfCalls)
                .rateLimitRps(child.getRateLimitRps() != null ? child.getRateLimitRps() : this.rateLimitRps)
                .bulkheadMaxConcurrentCalls(child.getBulkheadMaxConcurrentCalls() != null ? child.getBulkheadMaxConcurrentCalls() : this.bulkheadMaxConcurrentCalls)
                .build();
    }
}
