package com.daram.admin.management.sdkauth;

/** SDK 클라이언트 키 인증 모드. PERMISSIVE: 키가 없으면 통과(전환기), ENFORCE: 키 필수. */
public enum SdkAuthMode {
    PERMISSIVE,
    ENFORCE
}
