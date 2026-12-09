package com.daram.admin.management.service.validator;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.*;
import com.daram.admin.management.repository.SecretRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class StaticValidationService {

    private final SecretRepository secretRepository;
    private static final Set<String> ALLOWED_METHODS = Set.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS");

    /** 시크릿 참조는 초안의 projectKey+envType 범위 안에서만 실존 검증한다(타 프로젝트 시크릿 참조 차단). */
    public ValidationResult validate(ConfigurationSnapshot snapshot, String projectKey, EnvironmentType envType) {
        List<String> errors = new ArrayList<>();

        if (snapshot == null) {
            errors.add("Snapshot must not be null");
            return new ValidationResult(false, errors);
        }

        if (snapshot.getExternalSystems() != null) {
            for (ExternalSystemModel system : snapshot.getExternalSystems()) {
                validateSystem(system, projectKey, envType, errors);
            }
        }

        if (snapshot.getFeatureFlags() != null) {
            for (FeatureFlagModel flag : snapshot.getFeatureFlags()) {
                validateFeatureFlag(flag, errors);
            }
        }

        if (snapshot.getSystemPolicies() != null) {
            for (SystemPolicyModel policy : snapshot.getSystemPolicies()) {
                validatePolicy(policy, errors);
            }
        }

        return new ValidationResult(errors.isEmpty(), errors);
    }

    private void validateSystem(ExternalSystemModel system, String projectKey, EnvironmentType envType, List<String> errors) {
        if (system.getSystemId() == null || system.getSystemId().isBlank()) {
            errors.add("ExternalSystem systemId is required");
        }
        if (system.getBaseUrl() == null || system.getBaseUrl().isBlank()) {
            errors.add("ExternalSystem baseUrl is required for system: " + system.getSystemId());
        } else {
            try {
                URI uri = URI.create(system.getBaseUrl());
                if (uri.getScheme() == null || (!uri.getScheme().equalsIgnoreCase("http") && !uri.getScheme().equalsIgnoreCase("https"))) {
                    errors.add("BaseUrl must start with http:// or https:// for system: " + system.getSystemId());
                }
            } catch (Exception e) {
                errors.add("Invalid BaseUrl format for system: " + system.getSystemId());
            }
        }

        if (system.getDefaultResilienceConfig() != null) {
            validateResilienceConfig("System " + system.getSystemId(), system.getDefaultResilienceConfig(), errors);
        }

        // 시스템 단위 시크릿 Ref 도 API 단위(secretRefId)와 동일하게 실존 여부를 배포 전에 검증
        if (system.getSecretReference() != null
                && system.getSecretReference().getRefId() != null
                && !system.getSecretReference().getRefId().isBlank()) {
            String refId = system.getSecretReference().getRefId();
            if (secretRepository.findByRefIdAndProjectKeyAndEnvType(refId, projectKey, envType).isEmpty()) {
                errors.add("Secret reference '" + refId + "' not found in database for system: " + system.getSystemId());
            }
        }

        if (system.getApiGroups() != null) {
            for (ApiGroupModel group : system.getApiGroups()) {
                validateGroup(system.getSystemId(), group, projectKey, envType, errors);
            }
        }
    }

    private void validateGroup(String systemId, ApiGroupModel group, String projectKey, EnvironmentType envType, List<String> errors) {
        if (group.getGroupId() == null || group.getGroupId().isBlank()) {
            errors.add("ApiGroup groupId is required in system: " + systemId);
        }
        if (group.getApis() != null) {
            for (ApiDefinitionModel api : group.getApis()) {
                validateApi(systemId, group.getGroupId(), api, projectKey, envType, errors);
            }
        }
    }

    private void validateApi(String systemId, String groupId, ApiDefinitionModel api, String projectKey, EnvironmentType envType, List<String> errors) {
        String apiIdentifier = String.format("[%s/%s/%s]", systemId, groupId, api.getApiId());
        if (api.getApiId() == null || api.getApiId().isBlank()) {
            errors.add("apiId is required in " + apiIdentifier);
        }
        if (api.getHttpMethod() == null || !ALLOWED_METHODS.contains(api.getHttpMethod().toUpperCase())) {
            errors.add("Valid HTTP Method (GET, POST, etc.) is required in " + apiIdentifier);
        }
        if (api.getPath() == null || api.getPath().isBlank() || !api.getPath().startsWith("/")) {
            errors.add("Path must start with '/' in " + apiIdentifier);
        }
        if (api.getResilienceConfig() != null) {
            validateResilienceConfig(apiIdentifier, api.getResilienceConfig(), errors);
        }
        if (api.getSecretRefId() != null && !api.getSecretRefId().isBlank()) {
            if (secretRepository.findByRefIdAndProjectKeyAndEnvType(api.getSecretRefId(), projectKey, envType).isEmpty()) {
                errors.add("Secret reference '" + api.getSecretRefId() + "' not found in database for " + apiIdentifier);
            }
        }
    }

    private void validateResilienceConfig(String context, ResilienceConfig config, List<String> errors) {
        if (config.getConnectionTimeoutMs() != null && config.getConnectionTimeoutMs() <= 0) {
            errors.add("ConnectionTimeout must be > 0 in " + context);
        }
        if (config.getReadTimeoutMs() != null && config.getReadTimeoutMs() <= 0) {
            errors.add("ReadTimeout must be > 0 in " + context);
        }
        if (config.getMaxRetryAttempts() != null && (config.getMaxRetryAttempts() < 0 || config.getMaxRetryAttempts() > 10)) {
            errors.add("MaxRetryAttempts must be between 0 and 10 in " + context);
        }
        if (config.getRateLimitRps() != null && config.getRateLimitRps() <= 0) {
            errors.add("RateLimitRps must be > 0 in " + context);
        }
    }

    private void validateFeatureFlag(FeatureFlagModel flag, List<String> errors) {
        if (flag.getFlagKey() == null || flag.getFlagKey().isBlank()) {
            errors.add("FeatureFlag flagKey is required");
        }
        if (flag.getRolloutPercentage() != null && (flag.getRolloutPercentage() < 0 || flag.getRolloutPercentage() > 100)) {
            errors.add("Rollout percentage must be between 0 and 100 for flag: " + flag.getFlagKey());
        }
    }

    private void validatePolicy(SystemPolicyModel policy, List<String> errors) {
        if (policy.getPolicyKey() == null || policy.getPolicyKey().isBlank()) {
            errors.add("SystemPolicy policyKey is required");
        }
        if (policy.getDataType() == null) {
            errors.add("SystemPolicy dataType is required for policy: " + policy.getPolicyKey());
        }
    }

    public record ValidationResult(boolean valid, List<String> errors) {}
}
