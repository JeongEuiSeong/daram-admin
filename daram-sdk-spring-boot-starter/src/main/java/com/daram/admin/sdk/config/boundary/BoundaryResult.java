package com.daram.admin.sdk.config.boundary;

import java.util.List;

/** 설정 경계 검사 결과. */
public record BoundaryResult(ConfigBoundaryMode mode, boolean deployed, List<BoundaryViolation> violations) {

    public BoundaryResult {
        violations = List.copyOf(violations);
    }
}
