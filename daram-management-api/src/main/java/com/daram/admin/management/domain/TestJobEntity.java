package com.daram.admin.management.domain;

import com.daram.admin.common.enums.EnvironmentType;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "test_jobs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TestJobEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_id", nullable = false, unique = true, length = 64)
    private String jobId;

    @Column(name = "project_key", nullable = false, length = 64)
    private String projectKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "env_type", nullable = false, length = 32)
    private EnvironmentType envType;

    @Column(name = "target_api_id", nullable = false, length = 64)
    private String targetApiId;

    @Column(name = "request_spec_json", nullable = false, columnDefinition = "TEXT")
    private String requestSpecJson;

    @Column(name = "result_spec_json", columnDefinition = "TEXT")
    private String resultSpecJson;

    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private String status = "PENDING"; // PENDING, RUNNING, SUCCESS, FAILED

    @Column(name = "created_by", nullable = false, length = 64)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();

    @Column(name = "completed_at")
    private Instant completedAt;
}
