package com.daram.admin.management.domain;

import com.daram.admin.common.enums.EnvironmentType;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "batch_jobs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BatchJobEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "project_key", nullable = false, length = 64)
    private String projectKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "env_type", nullable = false, length = 32)
    private EnvironmentType envType;

    @Column(name = "job_key", nullable = false, length = 128)
    private String jobKey;

    @Column(name = "job_name", nullable = false, length = 128)
    private String jobName;

    @Column(name = "description", length = 512)
    private String description;

    @Column(name = "cron_expression", length = 64)
    private String cronExpression;

    @Column(name = "enabled", nullable = false)
    @Builder.Default
    private boolean enabled = true;

    @Column(name = "allow_concurrent", nullable = false)
    @Builder.Default
    private boolean allowConcurrent = false;

    @Column(name = "default_params_json", columnDefinition = "TEXT")
    private String defaultParamsJson;

    @Column(name = "config_version", nullable = false)
    @Builder.Default
    private Long configVersion = 1L;

    @Column(name = "worker_registered", nullable = false)
    @Builder.Default
    private boolean workerRegistered = false;

    @Column(name = "last_worker_seen_at")
    private Instant lastWorkerSeenAt;

    @Column(name = "created_by", length = 64)
    private String createdBy;

    @Column(name = "updated_by", length = 64)
    private String updatedBy;

    @Column(name = "created_at", nullable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    @Builder.Default
    private Instant updatedAt = Instant.now();
}
