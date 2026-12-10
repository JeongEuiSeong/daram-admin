package com.daram.admin.management.domain;

import com.daram.admin.common.enums.EnvironmentType;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "runtime_instances")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RuntimeInstanceEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "instance_id", nullable = false, unique = true, length = 128)
    private String instanceId;

    @Column(name = "project_key", nullable = false, length = 64)
    private String projectKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "env_type", nullable = false, length = 32)
    private EnvironmentType envType;

    @Column(name = "ip_address", length = 64)
    private String ipAddress;

    @Column(name = "current_snapshot_version")
    private Long currentSnapshotVersion;

    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private String status = "ACTIVE";

    @Column(name = "client_name", length = 48)
    private String clientName;

    @Column(name = "last_heartbeat_at", nullable = false)
    @Builder.Default
    private Instant lastHeartbeatAt = Instant.now();
}
