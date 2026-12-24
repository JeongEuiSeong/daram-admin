package com.daram.admin.management.security.session;

/** 세션 단위 시도 횟수의 용도. {@code session_attempt_counter.purpose} 에 이름 그대로 저장된다. */
public enum AttemptPurpose {
    /** 프로젝트 영구 삭제 등 재인증 OTP (한도 ProjectAdminService.MAX_REAUTH_OTP_FAILURES). */
    REAUTH_OTP,
    /** OTP 재발급 확인 단계의 새 OTP 번호 (한도 AuthService.PENDING_OTP_MAX_FAILURES). */
    OTP_REISSUE
}
