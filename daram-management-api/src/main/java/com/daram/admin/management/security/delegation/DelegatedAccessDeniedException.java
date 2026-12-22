package com.daram.admin.management.security.delegation;

import lombok.Getter;

/** 위임 권한 거부. message는 키 보유자에게 그대로 보여도 되는 짧은 한국어 문장이다. */
@Getter
public class DelegatedAccessDeniedException extends RuntimeException {

    private final int status;
    private final String code;

    public DelegatedAccessDeniedException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }
}
