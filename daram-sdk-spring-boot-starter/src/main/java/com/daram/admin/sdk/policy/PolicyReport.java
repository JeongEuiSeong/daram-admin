package com.daram.admin.sdk.policy;

import java.util.List;

/**
 * Snapshot of how declared policies relate to the currently loaded configuration snapshot.
 * Contains keys only, never values.
 */
public record PolicyReport(Long snapshotVersion,
                           List<String> declaredKeys,
                           List<String> missingInSnapshot,
                           List<String> usingFallback,
                           List<String> undeclaredReads) {
}
