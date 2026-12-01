package com.daram.admin.management.domain;

import com.daram.admin.common.enums.BatchCommandStatus;
import com.daram.admin.common.enums.BatchCommandType;
import com.daram.admin.common.enums.EnvironmentType;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "batch_trigger_commands")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BatchTriggerCommandEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "command_id", nullable = false, unique = true, length = 64)
    private String commandId;

    @Column(name = "project_key", nullable = false, length = 64)
    private String projectKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "env_type", nullable = false, length = 32)
    private EnvironmentType envType;

    @Column(name = "job_key", nullable = false, length = 128)
    private String jobKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "command_type", nullable = false, length = 32)
    private BatchCommandType commandType;

    @Column(name = "target_execution_id", length = 64)
    private String targetExecutionId;

    @Column(name = "params_json", columnDefinition = "TEXT")
    private String paramsJson;

    @Column(name = "requested_by", nullable = false, length = 64)
    private String requestedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private BatchCommandStatus status = BatchCommandStatus.PENDING;

    @Column(name = "claimed_by", length = 128)
    private String claimedBy;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "created_at", nullable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();
}
