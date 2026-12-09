package com.daram.admin.management.service;

/** 재인증 OTP 검증 실패. 컨트롤러가 세션 단위 연속 실패 횟수를 집계하는 데 사용한다. */
public class ReauthOtpException extends IllegalStateException {
    public ReauthOtpException(String message) {
        super(message);
    }
}
