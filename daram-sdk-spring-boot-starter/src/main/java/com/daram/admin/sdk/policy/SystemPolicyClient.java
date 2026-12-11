package com.daram.admin.sdk.policy;

import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.model.SystemPolicyModel;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.daram.admin.sdk.policy.PolicyResolution.Reason;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registered by {@code DaramAutoConfiguration}; not a component-scanned bean.
 */
@Slf4j
public class SystemPolicyClient {

    private final LocalSnapshotStore snapshotStore;
    private final ObjectMapper objectMapper;
    private final Map<String, DaramPolicy<?>> declared;

    private final Map<String, CachedResolution> cache = new ConcurrentHashMap<>();
    private final Map<String, WarnState> warnState = new ConcurrentHashMap<>();
    private final Set<String> undeclaredReads = ConcurrentHashMap.newKeySet();

    private record CachedResolution(Long version, DaramPolicy<?> policy, PolicyResolution<?> resolution) {
    }

    private static final class WarnState {
        final Long version;
        final Set<Reason> reasons = EnumSet.noneOf(Reason.class);
        boolean droppedWarned;

        WarnState(Long version) {
            this.version = version;
        }
    }

    public SystemPolicyClient(LocalSnapshotStore snapshotStore, ObjectMapper objectMapper) {
        this(snapshotStore, objectMapper, List.of());
    }

    public SystemPolicyClient(LocalSnapshotStore snapshotStore, ObjectMapper objectMapper,
                              List<DaramPolicyCatalog> catalogs) {
        this.snapshotStore = snapshotStore;
        this.objectMapper = objectMapper;
        Map<String, DaramPolicy<?>> byKey = new LinkedHashMap<>();
        for (DaramPolicyCatalog catalog : catalogs) {
            for (DaramPolicy<?> p : catalog.policies()) {
                DaramPolicy<?> existing = byKey.putIfAbsent(p.key(), p);
                if (existing != null && !existing.sameDeclaration(p)) {
                    throw new IllegalStateException("Conflicting policy declarations across catalogs for key: " + p.key());
                }
            }
        }
        this.declared = Collections.unmodifiableMap(byKey);
    }

    @SuppressWarnings("unchecked")
    public <T> T get(DaramPolicy<T> policy) {
        ConfigurationSnapshot snapshot = snapshotStore.get();
        Long version = snapshot != null ? snapshot.getVersion() : null;
        String key = policy.key();

        // Lock-free fast path: a hit never touches a ConcurrentHashMap bin lock.
        CachedResolution hit = cache.get(key);
        if (hit != null && Objects.equals(hit.version(), version) && hit.policy().sameDeclaration(policy)) {
            return (T) hit.resolution().value();
        }

        boolean[] fresh = {false};
        CachedResolution cached = cache.compute(key, (k, existing) -> {
            if (existing != null && Objects.equals(existing.version(), version)
                    && existing.policy().sameDeclaration(policy)) {
                return existing;
            }
            fresh[0] = true;
            return new CachedResolution(version, policy, policy.resolve(rawOf(snapshot, key), objectMapper));
        });

        PolicyResolution<T> resolution = (PolicyResolution<T>) cached.resolution();
        if (fresh[0]) {
            // WARN bookkeeping only when this call computed the resolution (once per version/declaration).
            logOnce(key, version, resolution);
        }
        return resolution.value();
    }

    public Set<String> declaredKeys() {
        return declared.keySet();
    }

    public PolicyReport report() {
        ConfigurationSnapshot snapshot = snapshotStore.get();
        List<String> missing = new ArrayList<>();
        List<String> fallback = new ArrayList<>();
        for (DaramPolicy<?> p : declared.values()) {
            SystemPolicyModel model = snapshot != null ? snapshot.findSystemPolicy(p.key()) : null;
            if (model == null) {
                missing.add(p.key());
            }
            if (p.resolve(rawOf(snapshot, p.key()), objectMapper).usedFallback()) {
                fallback.add(p.key());
            }
        }
        Collections.sort(missing);
        Collections.sort(fallback);
        return new PolicyReport(
                snapshot != null ? snapshot.getVersion() : null,
                new ArrayList<>(new TreeSet<>(declared.keySet())),
                missing,
                fallback,
                new ArrayList<>(new TreeSet<>(undeclaredReads)));
    }

    private void logOnce(String key, Long version, PolicyResolution<?> resolution) {
        Reason reason = resolution.reason();
        boolean warnReason = reason == Reason.INVALID || reason == Reason.OUT_OF_RANGE;
        boolean hasDropped = !resolution.droppedElements().isEmpty();
        if (!warnReason && !hasDropped) {
            return;
        }
        boolean[] logReason = {false};
        boolean[] logDropped = {false};
        warnState.compute(key, (k, state) -> {
            if (state == null || !Objects.equals(state.version, version)) {
                state = new WarnState(version);
            }
            if (warnReason && state.reasons.add(reason)) {
                logReason[0] = true;
            }
            if (hasDropped && !state.droppedWarned) {
                state.droppedWarned = true;
                logDropped[0] = true;
            }
            return state;
        });
        if (logReason[0]) {
            log.warn("[Daram 정책] {} 값을 쓸 수 없어 코드 기본값 사용 (사유: {})", key, reason);
        }
        if (logDropped[0]) {
            log.warn("[Daram 정책] {} 값에서 허용되지 않는 요소 {}개를 제외함", key, resolution.droppedElements().size());
        }
    }

    private static String rawOf(ConfigurationSnapshot snapshot, String key) {
        SystemPolicyModel model = snapshot != null ? snapshot.findSystemPolicy(key) : null;
        if (model == null) {
            return null;
        }
        return model.getCurrentValue() != null ? model.getCurrentValue() : model.getDefaultValue();
    }

    private void noteUndeclared(String policyKey) {
        if (policyKey != null && !declared.containsKey(policyKey) && undeclaredReads.add(policyKey)) {
            log.warn("[Daram 정책] 미선언 정책 읽기: {} — DaramPolicy로 선언하세요", policyKey);
        }
    }

    @Deprecated
    public String getString(String policyKey, String defaultValue) {
        noteUndeclared(policyKey);
        return readString(policyKey, defaultValue);
    }

    @Deprecated
    public Integer getInt(String policyKey, Integer defaultValue) {
        noteUndeclared(policyKey);
        String val = readString(policyKey, null);
        if (val == null) return defaultValue;
        try {
            return Integer.parseInt(val);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    @Deprecated
    public Double getDouble(String policyKey, Double defaultValue) {
        noteUndeclared(policyKey);
        String val = readString(policyKey, null);
        if (val == null) return defaultValue;
        try {
            return Double.parseDouble(val);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    @Deprecated
    public Boolean getBoolean(String policyKey, Boolean defaultValue) {
        noteUndeclared(policyKey);
        String val = readString(policyKey, null);
        if (val == null) return defaultValue;
        return Boolean.parseBoolean(val);
    }

    @Deprecated
    public <T> T getJson(String policyKey, Class<T> targetClass, T defaultValue) {
        noteUndeclared(policyKey);
        String json = readString(policyKey, null);
        if (json == null) return defaultValue;
        try {
            return objectMapper.readValue(json, targetClass);
        } catch (Exception e) {
            log.warn("Failed to parse JSON policy {}: {}", policyKey, e.getClass().getSimpleName());
            return defaultValue;
        }
    }

    private String readString(String policyKey, String defaultValue) {
        String val = rawOf(snapshotStore.get(), policyKey);
        return val != null ? val : defaultValue;
    }
}
