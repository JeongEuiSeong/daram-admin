package com.daram.admin.sdk.policy;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A named group of {@link DaramPolicy} declarations. Duplicate keys are allowed only when the
 * declarations are identical ({@link DaramPolicy#sameDeclaration}).
 */
public final class DaramPolicyCatalog {

    private final List<DaramPolicy<?>> policies;

    private DaramPolicyCatalog(List<DaramPolicy<?>> policies) {
        this.policies = policies;
    }

    public static DaramPolicyCatalog of(DaramPolicy<?>... policies) {
        return of(Arrays.asList(policies));
    }

    public static DaramPolicyCatalog of(Collection<? extends DaramPolicy<?>> policies) {
        Map<String, DaramPolicy<?>> byKey = new LinkedHashMap<>();
        for (DaramPolicy<?> p : policies) {
            DaramPolicy<?> existing = byKey.putIfAbsent(p.key(), p);
            if (existing != null && !existing.sameDeclaration(p)) {
                throw new IllegalArgumentException("Conflicting declarations for policy key: " + p.key());
            }
        }
        return new DaramPolicyCatalog(List.copyOf(byKey.values()));
    }

    public List<DaramPolicy<?>> policies() {
        return policies;
    }
}
