package com.daram.admin.sdk.idempotency;

public enum IdempotencyStatus {
    IN_PROGRESS, // 처리 진행 중 (동시성 락 선점)
    COMPLETED    // 처리 완료 (응답 캐싱됨)
}
