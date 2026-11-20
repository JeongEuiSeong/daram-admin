package com.daram.admin.management.service.merger;

import com.daram.admin.common.model.*;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Global -> Project -> Environment 계층 설정 상속 및 Override 머징 엔진
 */
@Service
public class ConfigurationMergeService {

    /**
     * globalConfig, projectConfig, envConfig 3단계를 순차적으로 병합합니다.
     */
    public ConfigurationSnapshot mergeHierarchy(
            ConfigurationSnapshot globalConfig,
            ConfigurationSnapshot projectConfig,
            ConfigurationSnapshot envConfig) {

        ConfigurationSnapshot result = new ConfigurationSnapshot();
        if (envConfig != null) {
            result.setProjectId(envConfig.getProjectId());
            result.setEnvironment(envConfig.getEnvironment());
            result.setVersion(envConfig.getVersion());
            result.setPublishedBy(envConfig.getPublishedBy());
            result.setPublishedAt(envConfig.getPublishedAt());
        }

        // 1. External Systems 병합
        Map<String, ExternalSystemModel> systemMap = new LinkedHashMap<>();
        mergeSystems(systemMap, globalConfig != null ? globalConfig.getExternalSystems() : null);
        mergeSystems(systemMap, projectConfig != null ? projectConfig.getExternalSystems() : null);
        mergeSystems(systemMap, envConfig != null ? envConfig.getExternalSystems() : null);
        result.setExternalSystems(new ArrayList<>(systemMap.values()));

        // 2. Feature Flags 병합 (동일 flagKey 기준 override)
        Map<String, FeatureFlagModel> flagMap = new LinkedHashMap<>();
        mergeFlags(flagMap, globalConfig != null ? globalConfig.getFeatureFlags() : null);
        mergeFlags(flagMap, projectConfig != null ? projectConfig.getFeatureFlags() : null);
        mergeFlags(flagMap, envConfig != null ? envConfig.getFeatureFlags() : null);
        result.setFeatureFlags(new ArrayList<>(flagMap.values()));

        // 3. System Policies 병합 (동일 policyKey 기준 override)
        Map<String, SystemPolicyModel> policyMap = new LinkedHashMap<>();
        mergePolicies(policyMap, globalConfig != null ? globalConfig.getSystemPolicies() : null);
        mergePolicies(policyMap, projectConfig != null ? projectConfig.getSystemPolicies() : null);
        mergePolicies(policyMap, envConfig != null ? envConfig.getSystemPolicies() : null);
        result.setSystemPolicies(new ArrayList<>(policyMap.values()));

        return result;
    }

    private void mergeSystems(Map<String, ExternalSystemModel> map, List<ExternalSystemModel> systems) {
        if (systems == null) return;
        for (ExternalSystemModel incoming : systems) {
            if (incoming.getSystemId() == null) continue;
            ExternalSystemModel existing = map.get(incoming.getSystemId());
            if (existing == null) {
                map.put(incoming.getSystemId(), copySystem(incoming));
            } else {
                // 상속 및 Override
                if (incoming.getName() != null) existing.setName(incoming.getName());
                if (incoming.getDescription() != null) existing.setDescription(incoming.getDescription());
                if (incoming.getBaseUrl() != null) existing.setBaseUrl(incoming.getBaseUrl());
                if (incoming.getAuthType() != null) existing.setAuthType(incoming.getAuthType());
                if (incoming.getSecretReference() != null) existing.setSecretReference(incoming.getSecretReference());
                if (incoming.getDefaultHeaders() != null) {
                    existing.getDefaultHeaders().putAll(incoming.getDefaultHeaders());
                }
                if (incoming.getDefaultResilienceConfig() != null) {
                    existing.setDefaultResilienceConfig(
                            existing.getDefaultResilienceConfig() != null
                                    ? existing.getDefaultResilienceConfig().mergeWith(incoming.getDefaultResilienceConfig())
                                    : incoming.getDefaultResilienceConfig()
                    );
                }
                // 그룹 및 API 병합
                mergeApiGroups(existing, incoming.getApiGroups());
            }
        }
    }

    private void mergeApiGroups(ExternalSystemModel targetSystem, List<ApiGroupModel> incomingGroups) {
        if (incomingGroups == null) return;
        Map<String, ApiGroupModel> groupMap = new LinkedHashMap<>();
        if (targetSystem.getApiGroups() != null) {
            for (ApiGroupModel g : targetSystem.getApiGroups()) {
                groupMap.put(g.getGroupId(), g);
            }
        }

        for (ApiGroupModel inGroup : incomingGroups) {
            if (inGroup.getGroupId() == null) continue;
            ApiGroupModel exGroup = groupMap.get(inGroup.getGroupId());
            if (exGroup == null) {
                groupMap.put(inGroup.getGroupId(), inGroup);
            } else {
                if (inGroup.getName() != null) exGroup.setName(inGroup.getName());
                if (inGroup.getDefaultHeaders() != null) {
                    exGroup.getDefaultHeaders().putAll(inGroup.getDefaultHeaders());
                }
                if (inGroup.getDefaultResilienceConfig() != null) {
                    exGroup.setDefaultResilienceConfig(
                            exGroup.getDefaultResilienceConfig() != null
                                    ? exGroup.getDefaultResilienceConfig().mergeWith(inGroup.getDefaultResilienceConfig())
                                    : inGroup.getDefaultResilienceConfig()
                    );
                }
                mergeApis(exGroup, inGroup.getApis(), targetSystem);
            }
        }
        targetSystem.setApiGroups(new ArrayList<>(groupMap.values()));
    }

    private void mergeApis(ApiGroupModel targetGroup, List<ApiDefinitionModel> incomingApis, ExternalSystemModel system) {
        if (incomingApis == null) return;
        Map<String, ApiDefinitionModel> apiMap = new LinkedHashMap<>();
        if (targetGroup.getApis() != null) {
            for (ApiDefinitionModel a : targetGroup.getApis()) {
                apiMap.put(a.getApiId(), a);
            }
        }

        for (ApiDefinitionModel inApi : incomingApis) {
            if (inApi.getApiId() == null) continue;
            ApiDefinitionModel exApi = apiMap.get(inApi.getApiId());
            if (exApi == null) {
                // 신규 API인 경우 상위(시스템/그룹) 기본 헤더 및 Resilience 적용
                applyDefaultsToApi(inApi, system, targetGroup);
                apiMap.put(inApi.getApiId(), inApi);
            } else {
                // Override
                if (inApi.getName() != null) exApi.setName(inApi.getName());
                if (inApi.getHttpMethod() != null) exApi.setHttpMethod(inApi.getHttpMethod());
                if (inApi.getPath() != null) exApi.setPath(inApi.getPath());
                if (inApi.getContentType() != null) exApi.setContentType(inApi.getContentType());
                if (inApi.getAuthType() != null) exApi.setAuthType(inApi.getAuthType());
                if (inApi.getSecretRefId() != null) exApi.setSecretRefId(inApi.getSecretRefId());
                if (inApi.getEnabled() != null) exApi.setEnabled(inApi.getEnabled());
                if (inApi.getIsIdempotent() != null) exApi.setIsIdempotent(inApi.getIsIdempotent());
                if (inApi.getTracingMode() != null) exApi.setTracingMode(inApi.getTracingMode());
                if (inApi.getHeaders() != null) exApi.getHeaders().putAll(inApi.getHeaders());
                if (inApi.getResilienceConfig() != null) {
                    exApi.setResilienceConfig(
                            exApi.getResilienceConfig() != null
                                    ? exApi.getResilienceConfig().mergeWith(inApi.getResilienceConfig())
                                    : inApi.getResilienceConfig()
                    );
                }
            }
        }
        targetGroup.setApis(new ArrayList<>(apiMap.values()));
    }

    private void applyDefaultsToApi(ApiDefinitionModel api, ExternalSystemModel system, ApiGroupModel group) {
        Map<String, String> mergedHeaders = new HashMap<>();
        if (system.getDefaultHeaders() != null) mergedHeaders.putAll(system.getDefaultHeaders());
        if (group.getDefaultHeaders() != null) mergedHeaders.putAll(group.getDefaultHeaders());
        if (api.getHeaders() != null) mergedHeaders.putAll(api.getHeaders());
        api.setHeaders(mergedHeaders);

        ResilienceConfig baseResilience = system.getDefaultResilienceConfig();
        if (baseResilience == null) baseResilience = new ResilienceConfig();
        if (group.getDefaultResilienceConfig() != null) {
            baseResilience = baseResilience.mergeWith(group.getDefaultResilienceConfig());
        }
        if (api.getResilienceConfig() != null) {
            baseResilience = baseResilience.mergeWith(api.getResilienceConfig());
        }
        api.setResilienceConfig(baseResilience);

        if (api.getAuthType() == null && system.getAuthType() != null) {
            api.setAuthType(system.getAuthType());
        }
        if (api.getSecretRefId() == null && system.getSecretReference() != null) {
            api.setSecretRefId(system.getSecretReference().getRefId());
        }
    }

    private void mergeFlags(Map<String, FeatureFlagModel> map, List<FeatureFlagModel> flags) {
        if (flags == null) return;
        for (FeatureFlagModel f : flags) {
            if (f.getFlagKey() == null) continue;
            map.put(f.getFlagKey(), f);
        }
    }

    private void mergePolicies(Map<String, SystemPolicyModel> map, List<SystemPolicyModel> policies) {
        if (policies == null) return;
        for (SystemPolicyModel p : policies) {
            if (p.getPolicyKey() == null) continue;
            map.put(p.getPolicyKey(), p);
        }
    }

    private ExternalSystemModel copySystem(ExternalSystemModel src) {
        return ExternalSystemModel.builder()
                .systemId(src.getSystemId())
                .name(src.getName())
                .description(src.getDescription())
                .baseUrl(src.getBaseUrl())
                .authType(src.getAuthType())
                .secretReference(src.getSecretReference())
                .defaultHeaders(src.getDefaultHeaders() != null ? new HashMap<>(src.getDefaultHeaders()) : new HashMap<>())
                .defaultResilienceConfig(src.getDefaultResilienceConfig() != null ? src.getDefaultResilienceConfig().mergeWith(null) : new ResilienceConfig())
                .apiGroups(src.getApiGroups() != null ? new ArrayList<>(src.getApiGroups()) : new ArrayList<>())
                .build();
    }
}
