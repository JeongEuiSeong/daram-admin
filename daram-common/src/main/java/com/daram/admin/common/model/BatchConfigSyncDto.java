package com.daram.admin.common.model;

import com.daram.admin.common.enums.EnvironmentType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * Control Plane(DB)이 관리하는 배치 잡 설정 정본(Source of Truth) DTO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BatchConfigSyncDto implements Serializable {
    private String projectKey;
    private EnvironmentType envType;
    private String jobKey;
    private String jobName;
    private String description;
    private String cronExpression;
    private boolean enabled;
    private boolean allowConcurrent;
    private String defaultParamsJson;
    private Long configVersion;
}
