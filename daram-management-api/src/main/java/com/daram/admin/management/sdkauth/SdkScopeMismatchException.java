package com.daram.admin.management.sdkauth;

/**
 * 키로 인증된 SDK 요청이 키의 project/env 범위를 벗어났다. SDK 컨트롤러 한정 advice 가 403 SDK_SCOPE_MISMATCH 로 매핑한다.
 * reason 은 고정 코드만 담는다(요청 값이나 원문 키를 넣지 않는다).
 */
public class SdkScopeMismatchException extends RuntimeException {

    private final String reason;

    public SdkScopeMismatchException(String reason) {
        super("SDK client key scope mismatch: " + reason);
        this.reason = reason;
    }

    public String getReason() {
        return reason;
    }
}
