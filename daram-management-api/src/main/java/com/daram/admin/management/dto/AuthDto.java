package com.daram.admin.management.dto;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.domain.UserStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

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
    public static class LoginSuccessResponse {
        private Long userId;
        private String username;
        private String email;
        private RoleType role;
        private String groupCode;
        private String groupName;
        private List<MenuPermissionDto> allowedMenus;
        private Instant lastLoginAt;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MenuPermissionDto {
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
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CreateUserRequest {
        private String username;
        private String password;
        private String email;
        private RoleType role;
        private Long groupId;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UpdateUserGroupRequest {
        private Long groupId;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PageAccessLogRequest {
        private String menuCode;
        private String path;
    }
}
