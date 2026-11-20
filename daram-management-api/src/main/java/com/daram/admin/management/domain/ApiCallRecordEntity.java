package com.daram.admin.management.domain;

import com.daram.admin.common.enums.EnvironmentType;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "api_call_records")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApiCallRecordEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "correlation_id", nullable = false, length = 64)
    private String correlationId;

    @Column(name = "trace_id", length = 64)
    private String traceId;

    @Column(name = "project_key", nullable = false, length = 64)
    private String projectKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "env_type", nullable = false, length = 32)
    private EnvironmentType envType;

    @Column(name = "system_id", nullable = false, length = 64)
    private String systemId;

    @Column(name = "api_id", nullable = false, length = 64)
    private String apiId;

    @Column(name = "http_method", nullable = false, length = 16)
    private String httpMethod;

    @Column(name = "endpoint", nullable = false, length = 512)
    private String endpoint;

    @Column(name = "status_code", nullable = false)
    private Integer statusCode;

    @Column(name = "response_time_ms", nullable = false)
    private Long responseTimeMs;

    @Column(name = "is_success", nullable = false)
    private Boolean isSuccess;

    @Column(name = "error_message", length = 1024)
    private String errorMessage;

    @Column(name = "is_test", nullable = false)
    @Builder.Default
    private Boolean isTest = false;

    @Column(name = "created_at", nullable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();
}
