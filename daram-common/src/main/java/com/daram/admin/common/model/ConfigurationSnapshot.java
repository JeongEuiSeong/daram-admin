package com.daram.admin.common.model;

import com.daram.admin.common.enums.EnvironmentType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConfigurationSnapshot implements Serializable {
    private String snapshotId;

    @Builder.Default
    private String schemaVersion = "1.0";

    private String projectId;
    private EnvironmentType environment;
    private Long version;

    @Builder.Default
    private List<ExternalSystemModel> externalSystems = new ArrayList<>();

    @Builder.Default
    private List<FeatureFlagModel> featureFlags = new ArrayList<>();

    @Builder.Default
    private List<SystemPolicyModel> systemPolicies = new ArrayList<>();

    @Builder.Default
    private Instant publishedAt = Instant.now();

    private String publishedBy;
    private String snapshotHash;

    /**
     * API ID로 빠른 검색
     */
    public ApiDefinitionModel findApiDefinition(String apiId) {
        if (externalSystems == null || apiId == null) {
            return null;
        }
        for (ExternalSystemModel system : externalSystems) {
            if (system.getApiGroups() != null) {
                for (ApiGroupModel group : system.getApiGroups()) {
                    if (group.getApis() != null) {
                        for (ApiDefinitionModel api : group.getApis()) {
                            if (apiId.equals(api.getApiId())) {
                                return api;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     * 시스템 ID로 빠른 검색
     */
    public ExternalSystemModel findExternalSystem(String systemId) {
        if (externalSystems == null || systemId == null) {
            return null;
        }
        for (ExternalSystemModel system : externalSystems) {
            if (systemId.equals(system.getSystemId())) {
                return system;
            }
        }
        return null;
    }

    /**
     * Feature Flag 검색
     */
    public FeatureFlagModel findFeatureFlag(String flagKey) {
        if (featureFlags == null || flagKey == null) {
            return null;
        }
        for (FeatureFlagModel flag : featureFlags) {
            if (flagKey.equals(flag.getFlagKey())) {
                return flag;
            }
        }
        return null;
    }

    /**
     * System Policy 검색
     */
    public SystemPolicyModel findSystemPolicy(String policyKey) {
        if (systemPolicies == null || policyKey == null) {
            return null;
        }
        for (SystemPolicyModel policy : systemPolicies) {
            if (policyKey.equals(policy.getPolicyKey())) {
                return policy;
            }
        }
        return null;
    }
}
