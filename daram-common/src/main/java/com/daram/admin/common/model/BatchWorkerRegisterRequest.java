package com.daram.admin.common.model;

import com.daram.admin.common.enums.EnvironmentType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BatchWorkerRegisterRequest {
    private String instanceId;
    private String projectKey;
    private EnvironmentType envType;
    private List<String> jobKeys;
}
