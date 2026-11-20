package com.daram.admin.management.domain;

public enum UserStatus {
    ACTIVE,   // 정상
    LOCKED,   // 5회 비밀번호/OTP 오류로 잠김 (최고관리자 해제 필요)
    DORMANT   // 90일 이상 장기 미접속 휴면
}
