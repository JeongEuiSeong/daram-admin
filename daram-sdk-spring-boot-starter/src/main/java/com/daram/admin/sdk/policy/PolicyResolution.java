package com.daram.admin.sdk.policy;

import java.util.List;

/**
 * Result of resolving a raw policy value against a {@link DaramPolicy} declaration.
 *
 * @param value           resolved value (the code fallback when {@code usedFallback} is true)
 * @param usedFallback    whether the declared fallback was used
 * @param reason          why this outcome was chosen
 * @param droppedElements StringList elements discarded by the element pattern (never null)
 */
public record PolicyResolution<T>(T value, boolean usedFallback, Reason reason, List<String> droppedElements) {

    public enum Reason { OK, MISSING, INVALID, OUT_OF_RANGE }

    public PolicyResolution {
        droppedElements = droppedElements == null ? List.of() : List.copyOf(droppedElements);
    }
}
