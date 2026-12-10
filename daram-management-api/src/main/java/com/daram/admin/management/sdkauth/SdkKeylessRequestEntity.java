package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "sdk_keyless_requests")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SdkKeylessRequestEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "project_key", nullable = false, length = 64)
    private String projectKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "env_type", nullable = false, length = 32)
    private EnvironmentType envType;

    @Column(name = "instance_id", nullable = false, length = 128)
    @Builder.Default
    private String instanceId = "";

    @Column(name = "path_group", nullable = false, length = 32)
    private String pathGroup;

    @Column(name = "first_seen_at", nullable = false)
    private Instant firstSeenAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "hit_count", nullable = false)
    @Builder.Default
    private long hitCount = 0L;
}
