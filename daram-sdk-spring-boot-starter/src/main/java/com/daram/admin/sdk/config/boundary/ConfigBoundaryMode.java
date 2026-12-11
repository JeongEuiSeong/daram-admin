package com.daram.admin.sdk.config.boundary;

/** 설정 경계 검사 모드. OFF: 검사 안 함, WARN: 위반마다 경고 로그, STRICT: 위반 시 기동 실패. */
public enum ConfigBoundaryMode {
    OFF, WARN, STRICT
}
