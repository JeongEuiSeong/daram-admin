package com.daram.admin.management.domain;

import com.daram.admin.common.enums.RoleType;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "username", nullable = false, unique = true, length = 64)
    private String username;

    @Column(name = "password_hash", nullable = false, length = 128)
    private String passwordHash;

    @Column(name = "email", nullable = false, length = 128)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 32)
    private RoleType role;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private UserStatus status = UserStatus.ACTIVE;

    @Column(name = "failed_login_attempts", nullable = false)
    @Builder.Default
    private Integer failedLoginAttempts = 0;

    @Column(name = "locked_at")
    private Instant lockedAt;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "password_changed_at", nullable = false)
    @Builder.Default
    private Instant passwordChangedAt = Instant.now();

    @Column(name = "otp_secret", length = 64)
    private String otpSecret;

    @Column(name = "otp_enabled", nullable = false)
    @Builder.Default
    private Boolean otpEnabled = true;

    @Column(name = "group_id")
    private Long groupId;

    /**
     * 쉼표로 구분된 허용 프로젝트 키 (null이면 전체 허용)
     */
    @Column(name = "allowed_projects", length = 256)
    private String allowedProjects;

    /** 마지막으로 사용된 OTP 코드 (재사용 방지) */
    @Column(name = "last_otp_code", length = 8)
    private String lastOtpCode;

    @Column(name = "last_otp_at")
    private Instant lastOtpAt;

    /** 임시 비밀번호로 로그인한 경우 다른 기능을 쓰기 전에 비밀번호를 바꿔야 한다 */
    @Column(name = "must_change_password", nullable = false)
    @Builder.Default
    private Boolean mustChangePassword = false;

    /** 임시 비밀번호 유효 기한 (발급 후 24시간) */
    @Column(name = "temp_password_expires_at")
    private Instant tempPasswordExpiresAt;

    /** 최고관리자가 잠금·휴면을 해제한 시각 (휴면 판정 기준에 포함) */
    @Column(name = "reactivated_at")
    private Instant reactivatedAt;

    @Column(name = "created_at", nullable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();
}
