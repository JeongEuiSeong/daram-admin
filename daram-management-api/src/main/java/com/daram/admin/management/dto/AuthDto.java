package com.daram.admin.management.dto;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.UserStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public class AuthDto {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LoginRequest {
        private String username;
        private String password;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TotpVerifyRequest {
        private String username;
        private String otpCode;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Step1Response {
        private String step; // "REQUIRE_OTP", "REQUIRE_OTP_SETUP"
        private String username;
        private String otpSecret;
        private String qrCodeUrl;
        private String message;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LoginSuccessResponse implements Serializable {
        private static final long serialVersionUID = 1L;

        private Long userId;
        private String username;
        private String email;
        private RoleType role;
        private String groupCode;
        private String groupName;
        private List<MenuPermissionDto> allowedMenus;
        /** 프로젝트별 역할 (ACTIVE 프로젝트만). SUPER_ADMIN은 빈 맵 — role 로 전체 권한을 판단한다. */
        private Map<String, ProjectRole> projectRoles;
        private Instant lastLoginAt;
        /** 임시 비밀번호로 로그인함: 비밀번호를 바꾸기 전까지 다른 기능 사용 불가 */
        private boolean mustChangePassword;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChangePasswordRequest {
        private String currentPassword;
        private String newPassword;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OtpReissueStartRequest {
        private String currentPassword;
        private String otpCode;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OtpCodeRequest {
        private String otpCode;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OtpReissueStartResponse {
        private String otpSecret;
        private String otpAuthUrl;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MyProfileResponse {
        private String username;
        private String email;
        private RoleType role;
        private Instant lastLoginAt;
        private Instant passwordChangedAt;
        private boolean mustChangePassword;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MenuPermissionDto implements Serializable {
        private static final long serialVersionUID = 1L;

        private String menuCode;
        private String menuName;
        private String path;
        private String icon;
        private Integer orderNo;
        private boolean canRead;
        private boolean canWrite;
        private List<String> apiPatterns;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserSummaryDto {
        private Long id;
        private String username;
        private String email;
        private RoleType role;
        private UserStatus status;
        private Integer failedLoginAttempts;
        private Instant lockedAt;
        private Instant lastLoginAt;
        private Instant passwordChangedAt;
        private Long groupId;
        private String groupName;
        private Boolean otpEnabled;
        private Instant createdAt;
        /** 조회자가 볼 수 있는 프로젝트의 역할만 포함 (운영자: 자기 운영 프로젝트로 제한). */
        private Map<String, ProjectRole> projectRoles;
        /** 쓸 수 있는(폐기·만료 제외) MCP 키 수. 최고 관리자 조회에만 채우고 운영자 조회에서는 null. */
        private Long activeMcpKeyCount;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CreateUserRequest {
        private String username;
        private String password;
        private String email;
        /** 프로젝트 멤버십. 비 SUPER_ADMIN 요청자는 1개 이상 필수이며 모두 본인이 OPERATOR인 프로젝트여야 한다. */
        private List<MembershipRequest> memberships;
        /** 최고관리자 계정 생성 (SUPER_ADMIN 요청자만 허용, 멤버십 없이). */
        private boolean superAdmin;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MembershipRequest {
        private String projectKey;
        private ProjectRole role;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PageAccessLogRequest {
        private String menuCode;
        private String path;
    }
}
