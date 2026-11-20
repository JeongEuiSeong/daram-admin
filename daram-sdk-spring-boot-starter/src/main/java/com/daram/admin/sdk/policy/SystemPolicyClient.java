package com.daram.admin.sdk.policy;

import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.model.SystemPolicyModel;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class SystemPolicyClient {

    private final LocalSnapshotStore snapshotStore;
    private final ObjectMapper objectMapper;

    public String getString(String policyKey, String defaultValue) {
        SystemPolicyModel policy = getPolicy(policyKey);
        if (policy == null) return defaultValue;
        String val = policy.getCurrentValue() != null ? policy.getCurrentValue() : policy.getDefaultValue();
        return val != null ? val : defaultValue;
    }

    public Integer getInt(String policyKey, Integer defaultValue) {
        String val = getString(policyKey, null);
        if (val == null) return defaultValue;
        try {
            return Integer.parseInt(val);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public Double getDouble(String policyKey, Double defaultValue) {
        String val = getString(policyKey, null);
        if (val == null) return defaultValue;
        try {
            return Double.parseDouble(val);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public Boolean getBoolean(String policyKey, Boolean defaultValue) {
        String val = getString(policyKey, null);
        if (val == null) return defaultValue;
        return Boolean.parseBoolean(val);
    }

    public <T> T getJson(String policyKey, Class<T> targetClass, T defaultValue) {
        String json = getString(policyKey, null);
        if (json == null) return defaultValue;
        try {
            return objectMapper.readValue(json, targetClass);
        } catch (Exception e) {
            log.warn("Failed to parse JSON policy {}: {}", policyKey, e.getMessage());
            return defaultValue;
        }
    }

    private SystemPolicyModel getPolicy(String policyKey) {
        ConfigurationSnapshot snapshot = snapshotStore.get();
        return snapshot != null ? snapshot.findSystemPolicy(policyKey) : null;
    }
}
