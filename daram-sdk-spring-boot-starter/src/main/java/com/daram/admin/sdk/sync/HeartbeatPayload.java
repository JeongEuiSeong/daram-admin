package com.daram.admin.sdk.sync;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.sdk.policy.PolicyReport;
import com.daram.admin.sdk.policy.SystemPolicyClient;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Heartbeat body. Policy fields carry key names only, never values.
 * {@code null} policy lists mean "report unavailable" (server clears the stored report and shows unknown);
 * empty lists mean "reported, nothing declared".
 */
public record HeartbeatPayload(String instanceId,
                               String projectKey,
                               EnvironmentType envType,
                               String ipAddress,
                               Long currentVersion,
                               List<String> declaredPolicyKeys,
                               List<String> fallbackPolicyKeys) {

    public static HeartbeatPayload of(String instanceId, String projectKey, EnvironmentType envType,
                                      String ipAddress, Long currentVersion, SystemPolicyClient policyClient) {
        List<String> declared = List.of();
        List<String> fallback = List.of();
        if (policyClient != null) {
            declared = null;
            fallback = null;
            try {
                PolicyReport report = policyClient.report();
                if (report != null) {
                    declared = new ArrayList<>(new TreeSet<>(report.declaredKeys()));
                    TreeSet<String> onlyFallback = new TreeSet<>(report.usingFallback());
                    onlyFallback.removeAll(report.missingInSnapshot());
                    fallback = new ArrayList<>(onlyFallback);
                }
            } catch (RuntimeException e) {
                declared = null;
                fallback = null;
            }
        }
        return new HeartbeatPayload(instanceId, projectKey, envType, ipAddress, currentVersion, declared, fallback);
    }
}
