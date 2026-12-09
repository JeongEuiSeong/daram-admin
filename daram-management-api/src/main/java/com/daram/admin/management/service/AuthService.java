package com.daram.admin.management.service;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.*;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.repository.*;
import com.daram.admin.management.security.policy.PasswordValidator;
import com.daram.admin.management.security.session.SessionControlManager;
import com.daram.admin.management.security.totp.TotpUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {

    public static final String SESSION_USER_KEY = "LOGGED_IN_USER";
    public static final String SESSION_PRE_AUTH_USERNAME = "PRE_AUTH_USERNAME";

    private final UserRepository userRepository;
    private final UserGroupRepository groupRepository;
    private final MenuRepository menuRepository;
    private final GroupMenuRepository groupMenuRepository;
    private final PageAccessLogRepository pageAccessLogRepository;
    private final PasswordEncoder passwordEncoder;
    private final SessionControlManager sessionControlManager;
    private final AuditLogService auditLogService;
    private final Clock clock;

    /**
     * 1단계 로그인: ID & PW 검증
     * - 패스워드 5회 오류 시 즉시 LOCKED
     * - 90일 미접속 시 DORMANT 차단
     * - 예외 발생 시에도 실패 횟수 및 잠금 상태가 DB에 영속화되도록 noRollbackFor 적용
     */
    @Transactional(noRollbackFor = {IllegalArgumentException.class, IllegalStateException.class})
    public AuthDto.Step1Response loginStep1(AuthDto.LoginRequest request, HttpServletRequest httpRequest) {
        String username = request.getUsername();
        String clientIp = extractClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        UserEntity user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("아이디 또는 비밀번호가 올바르지 않습니다."));

        // 1. 계정 잠김 여부 확인
        if (user.getStatus() == UserStatus.LOCKED) {
            auditLogService.logWithContext("LOGIN_BLOCKED_LOCKED", "User", username, username,
                    "Locked account login attempt", clientIp, userAgent, null, null, null, 403, null, null);
            throw new IllegalStateException("비밀번호 또는 OTP 5회 오류로 계정이 잠겼습니다. 최고 관리자에게 해제를 요청하세요.");
        }

        // 2. 90일 장기 미접속 휴면 확인
        if (user.getStatus() == UserStatus.DORMANT) {
            auditLogService.logWithContext("LOGIN_BLOCKED_DORMANT", "User", username, username,
                    "Dormant account login attempt", clientIp, userAgent, null, null, null, 403, null, null);
            throw new IllegalStateException("90일 동안 로그인하지 않아 계정이 비활성화(휴면)되었습니다. 최고 관리자에게 문의하세요.");
        }

        if (user.getLastLoginAt() != null) {
            long daysSinceLastLogin = Duration.between(user.getLastLoginAt(), Instant.now()).toDays();
            if (daysSinceLastLogin >= 90) {
                user.setStatus(UserStatus.DORMANT);
                userRepository.save(user);
                auditLogService.logWithContext("ACCOUNT_DORMANT_SWITCHED", "User", username, username,
                        "Switched to DORMANT due to 90 days inactivity", clientIp, userAgent, null, null, null, 403, null, null);
                throw new IllegalStateException("90일 동안 로그인하지 않아 계정이 비활성화(휴면)되었습니다. 최고 관리자에게 문의하세요.");
            }
        }

        // 3. 비밀번호 검증
        if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            int attempts = user.getFailedLoginAttempts() + 1;
            user.setFailedLoginAttempts(attempts);

            if (attempts >= 5) {
                user.setStatus(UserStatus.LOCKED);
                user.setLockedAt(Instant.now());
                userRepository.save(user);
                auditLogService.logWithContext("ACCOUNT_LOCKED_5_ATTEMPTS", "User", username, username,
                        "Account locked due to 5 consecutive failed passwords", clientIp, userAgent, null, null, null, 403, null, null);
                throw new IllegalStateException("비밀번호 5회 연속 오류로 계정이 잠겼습니다. 최고 관리자에게 해제를 요청하세요.");
            }

            userRepository.save(user);
            auditLogService.logWithContext("LOGIN_FAILED_PW", "User", username, username,
                    "Failed password attempt: " + attempts + "/5", clientIp, userAgent, null, null, null, 401, null, null);
            throw new IllegalArgumentException(String.format("비밀번호가 올바르지 않습니다. (연속 실패: %d/5회)", attempts));
        }

        // 4. 1단계 통과 -> 세션에 1차 인증 완료 사용자명 임시 보관
        HttpSession session = httpRequest.getSession(true);
        session.setAttribute(SESSION_PRE_AUTH_USERNAME, username);

        // 5. OTP 등록 여부 확인
        if (user.getOtpSecret() == null || user.getOtpSecret().isBlank()) {
            // 신규 사용자: OTP Secret 키 발급 및 QR 코드 주소 안내
            String newSecret = TotpUtil.generateSecretKey();
            user.setOtpSecret(newSecret);
            user.setOtpEnabled(true);
            userRepository.save(user);

            String qrUrl = TotpUtil.getOtpAuthUrl("DaramAdmin", user.getUsername(), newSecret);
            return AuthDto.Step1Response.builder()
                    .step("REQUIRE_OTP_SETUP")
                    .username(username)
                    .otpSecret(newSecret)
                    .qrCodeUrl(qrUrl)
                    .message("최초 로그인입니다. Google Authenticator 앱에 QR 코드를 등록하고 생성된 6자리 번호를 입력하세요.")
                    .build();
        }

        return AuthDto.Step1Response.builder()
                .step("REQUIRE_OTP")
                .username(username)
                .message("Google Authenticator에 표시된 6자리 일회용 비밀번호(OTP)를 입력하세요.")
                .build();
    }

    /**
     * 2단계 로그인: Google OTP (TOTP) 검증 및 최종 세션 생성
     */
    @Transactional(noRollbackFor = {IllegalArgumentException.class, IllegalStateException.class})
    public AuthDto.LoginSuccessResponse verifyOtpAndCompleteLogin(AuthDto.TotpVerifyRequest request, HttpServletRequest httpRequest) {
        String username = request.getUsername();
        String clientIp = extractClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        UserEntity user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));

        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new IllegalStateException("계정이 비활성 또는 잠김 상태입니다.");
        }

        // OTP 코드 검증 (현재 시간 기준 30초 오차 허용)
        boolean valid = TotpUtil.verifyCode(user.getOtpSecret(), request.getOtpCode());
        if (!valid) {
            int attempts = user.getFailedLoginAttempts() + 1;
            user.setFailedLoginAttempts(attempts);

            if (attempts >= 5) {
                user.setStatus(UserStatus.LOCKED);
                user.setLockedAt(Instant.now());
                userRepository.save(user);
                auditLogService.logWithContext("ACCOUNT_LOCKED_OTP_5_ATTEMPTS", "User", username, username,
                        "Account locked due to 5 failed OTP attempts", clientIp, userAgent, null, null, null, 403, null, null);
                throw new IllegalStateException("인증 5회 연속 오류로 계정이 잠겼습니다. 최고 관리자에게 해제를 요청하세요.");
            }

            userRepository.save(user);
            auditLogService.logWithContext("LOGIN_FAILED_OTP", "User", username, username,
                    "Failed OTP attempt: " + attempts + "/5", clientIp, userAgent, null, null, null, 401, null, null);
            throw new IllegalArgumentException(String.format("Google OTP 번호가 올바르지 않습니다. (연속 실패: %d/5회)", attempts));
        }

        // 로그인 완전 성공!
        recordOtpUse(user, request.getOtpCode());
        user.setFailedLoginAttempts(0);
        user.setLastLoginAt(Instant.now());
        userRepository.save(user);

        // 정식 세션 생성 (15분 타임아웃)
        HttpSession session = httpRequest.getSession(true);
        session.removeAttribute(SESSION_PRE_AUTH_USERNAME);
        session.setMaxInactiveInterval(15 * 60); // 15분 세션 유휴 타임아웃

        // 중복 로그인 방지: 동일 계정의 기존 접속 세션 즉각 강제 파기!
        sessionControlManager.registerSession(username, session);

        AuthDto.LoginSuccessResponse response = buildSessionUser(user);

        session.setAttribute(SESSION_USER_KEY, response);

        auditLogService.logWithContext("LOGIN_SUCCESS", "User", username, username,
                "2FA Authentication succeeded. Session created with 15m timeout", clientIp, userAgent, null, null, null, 200, null, null);

        return response;
    }

    /** 재인증(영구 삭제 등)에서 같은 OTP 를 재사용할 수 없는 시간 창 */
    private static final Duration OTP_REUSE_WINDOW = Duration.ofSeconds(90);

    /**
     * 민감 작업 재인증용 OTP 검증. 유효한 TOTP 이면서, 직전에 사용된 동일 코드가 90초 이내에 다시 쓰이지 않아야 한다.
     * 성공 시 사용한 코드/시각을 기록해 재사용(replay)을 차단한다. 실패는 false (계정 잠금 카운트는 건드리지 않음).
     */
    @Transactional
    public boolean verifyOtpForReauth(String username, String otpCode) {
        if (username == null || otpCode == null) {
            return false;
        }
        UserEntity user = userRepository.findByUsername(username).orElse(null);
        if (user == null || user.getStatus() != UserStatus.ACTIVE
                || !TotpUtil.verifyCode(user.getOtpSecret(), otpCode)) {
            return false;
        }
        if (otpCode.equals(user.getLastOtpCode()) && user.getLastOtpAt() != null
                && Duration.between(user.getLastOtpAt(), Instant.now(clock)).compareTo(OTP_REUSE_WINDOW) < 0) {
            return false;
        }
        recordOtpUse(user, otpCode);
        userRepository.save(user);
        return true;
    }

    private void recordOtpUse(UserEntity user, String otpCode) {
        user.setLastOtpCode(otpCode);
        user.setLastOtpAt(Instant.now(clock));
    }

    /**
     * 로그인 성공 시 세션에 저장할 사용자 DTO를 구성한다 (허용 메뉴 + 그룹 정보).
     */
    public AuthDto.LoginSuccessResponse buildSessionUser(UserEntity user) {
        // 허용 메뉴 권한 계산
        List<AuthDto.MenuPermissionDto> allowedMenus = getMenusForUser(user);

        UserGroupEntity group = user.getGroupId() != null ? groupRepository.findById(user.getGroupId()).orElse(null) : null;

        return AuthDto.LoginSuccessResponse.builder()
                .userId(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .role(user.getRole())
                .groupCode(group != null ? group.getGroupCode() : "NONE")
                .groupName(group != null ? group.getGroupName() : "미지정")
                .allowedMenus(allowedMenus)
                .lastLoginAt(user.getLastLoginAt())
                .build();
    }

    /**
     * 최고 관리자의 계정 잠금 해제 (Unlock)
     */
    @Transactional
    public void unlockUser(Long targetUserId, String operatorUsername) {
        UserEntity operator = userRepository.findByUsername(operatorUsername)
                .orElseThrow(() -> new IllegalArgumentException("관리자를 찾을 수 없습니다."));

        if (operator.getRole() != RoleType.SUPER_ADMIN) {
            throw new SecurityException("계정 잠금 해제는 최고 관리자(SUPER_ADMIN)만 수행할 수 있습니다.");
        }

        UserEntity targetUser = userRepository.findById(targetUserId)
                .orElseThrow(() -> new IllegalArgumentException("대상 사용자를 찾을 수 없습니다."));

        UserStatus prevStatus = targetUser.getStatus();
        targetUser.setStatus(UserStatus.ACTIVE);
        targetUser.setFailedLoginAttempts(0);
        targetUser.setLockedAt(null);
        userRepository.save(targetUser);

        auditLogService.logWithContext("UNLOCK_USER", "User", String.valueOf(targetUserId), operatorUsername,
                String.format("User '%s' unlocked (Previous status: %s)", targetUser.getUsername(), prevStatus),
                null, null, null, "POST", "/api/v1/auth/users/" + targetUserId + "/unlock", 200,
                "{\"status\":\"" + prevStatus + "\"}", "{\"status\":\"ACTIVE\"}");
    }

    /**
     * 신규 사용자 등록 (비밀번호 복잡도 체크)
     */
    @Transactional
    public UserEntity createUser(AuthDto.CreateUserRequest request, String operatorUsername) {
        UserEntity operator = userRepository.findByUsername(operatorUsername)
                .orElseThrow(() -> new IllegalArgumentException("관리자를 찾을 수 없습니다."));

        if (operator.getRole() != RoleType.SUPER_ADMIN) {
            throw new SecurityException("신규 사용자 등록은 최고 관리자(SUPER_ADMIN)만 가능합니다.");
        }

        if (userRepository.existsByUsername(request.getUsername())) {
            throw new IllegalArgumentException("이미 존재하는 사용자 아이디입니다.");
        }

        // 금융권 비밀번호 복잡도 엄격 검증!
        PasswordValidator.validate(request.getPassword(), request.getUsername());

        String otpSecret = TotpUtil.generateSecretKey();
        UserEntity newUser = UserEntity.builder()
                .username(request.getUsername())
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .email(request.getEmail())
                .role(request.getRole() != null ? request.getRole() : RoleType.OPERATOR)
                .groupId(request.getGroupId() != null ? request.getGroupId() : 2L)
                .status(UserStatus.ACTIVE)
                .failedLoginAttempts(0)
                .otpSecret(otpSecret)
                .otpEnabled(true)
                .passwordChangedAt(Instant.now())
                .build();

        UserEntity saved = userRepository.save(newUser);
        auditLogService.log("CREATE_USER", "User", saved.getUsername(), operatorUsername, "New user created");
        return saved;
    }

    /**
     * 사용자 그룹 변경
     */
    @Transactional
    public void updateUserGroup(Long userId, Long newGroupId, String operatorUsername) {
        UserEntity operator = userRepository.findByUsername(operatorUsername)
                .orElseThrow(() -> new IllegalArgumentException("관리자를 찾을 수 없습니다."));

        if (operator.getRole() != RoleType.SUPER_ADMIN) {
            throw new SecurityException("사용자 권한 그룹 변경은 최고 관리자만 가능합니다.");
        }

        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));

        Long oldGroup = user.getGroupId();
        user.setGroupId(newGroupId);
        userRepository.save(user);

        // 권한 변경 시 기존 세션 즉각 만료하여 새 권한을 다시 로드하도록 강제
        sessionControlManager.forceExpireUser(user.getUsername());

        auditLogService.log("UPDATE_USER_GROUP", "User", user.getUsername(), operatorUsername,
                String.format("Group changed from %d to %d", oldGroup, newGroupId));
    }

    /**
     * 사용자별 허용 메뉴 및 API 패턴 목록 조회
     */
    public List<AuthDto.MenuPermissionDto> getMenusForUser(UserEntity user) {
        List<MenuEntity> allMenus = menuRepository.findAllByOrderByOrderNoAsc();
        if (user.getRole() == RoleType.SUPER_ADMIN) {
            // 슈퍼어드민은 모든 메뉴에 대한 R/W 권한 보유
            List<AuthDto.MenuPermissionDto> result = new ArrayList<>();
            for (MenuEntity m : allMenus) {
                result.add(AuthDto.MenuPermissionDto.builder()
                        .menuCode(m.getMenuCode())
                        .menuName(m.getMenuName())
                        .path(m.getPath())
                        .icon(m.getIcon())
                        .orderNo(m.getOrderNo())
                        .canRead(true)
                        .canWrite(true)
                        .apiPatterns(m.getApiPatterns() != null ? Arrays.asList(m.getApiPatterns().split(",")) : List.of())
                        .build());
            }
            return result;
        }

        if (user.getGroupId() == null) {
            return List.of();
        }

        List<GroupMenuEntity> groupMenus = groupMenuRepository.findByGroupId(user.getGroupId());
        Map<String, GroupMenuEntity> permissionMap = new HashMap<>();
        for (GroupMenuEntity gm : groupMenus) {
            permissionMap.put(gm.getMenuCode(), gm);
        }

        List<AuthDto.MenuPermissionDto> result = new ArrayList<>();
        for (MenuEntity m : allMenus) {
            GroupMenuEntity gm = permissionMap.get(m.getMenuCode());
            if (gm != null && gm.getCanRead()) {
                result.add(AuthDto.MenuPermissionDto.builder()
                        .menuCode(m.getMenuCode())
                        .menuName(m.getMenuName())
                        .path(m.getPath())
                        .icon(m.getIcon())
                        .orderNo(m.getOrderNo())
                        .canRead(gm.getCanRead())
                        .canWrite(gm.getCanWrite())
                        .apiPatterns(m.getApiPatterns() != null ? Arrays.asList(m.getApiPatterns().split(",")) : List.of())
                        .build());
            }
        }
        return result;
    }

    /**
     * 화면 접근 로그 기록 (금융권 접속 감사)
     */
    public void recordPageAccess(String username, String menuCode, String path, HttpServletRequest httpRequest) {
        String clientIp = extractClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");
        String sessionId = httpRequest.getSession(false) != null ? httpRequest.getSession(false).getId() : null;

        PageAccessLogEntity logEntity = PageAccessLogEntity.builder()
                .username(username != null ? username : "ANONYMOUS")
                .menuCode(menuCode)
                .path(path)
                .clientIp(clientIp)
                .userAgent(userAgent)
                .sessionId(sessionId)
                .createdAt(Instant.now())
                .build();

        pageAccessLogRepository.save(logEntity);
    }

    public List<AuthDto.UserSummaryDto> listUsers() {
        List<UserEntity> users = userRepository.findAll();
        Map<Long, String> groupNames = new HashMap<>();
        groupRepository.findAll().forEach(g -> groupNames.put(g.getId(), g.getGroupName()));

        List<AuthDto.UserSummaryDto> list = new ArrayList<>();
        for (UserEntity u : users) {
            list.add(AuthDto.UserSummaryDto.builder()
                    .id(u.getId())
                    .username(u.getUsername())
                    .email(u.getEmail())
                    .role(u.getRole())
                    .status(u.getStatus())
                    .failedLoginAttempts(u.getFailedLoginAttempts())
                    .lockedAt(u.getLockedAt())
                    .lastLoginAt(u.getLastLoginAt())
                    .passwordChangedAt(u.getPasswordChangedAt())
                    .groupId(u.getGroupId())
                    .groupName(groupNames.getOrDefault(u.getGroupId(), "미지정"))
                    .otpEnabled(u.getOtpEnabled())
                    .createdAt(u.getCreatedAt())
                    .build());
        }
        return list;
    }

    public List<UserGroupEntity> listGroups() {
        return groupRepository.findAll();
    }

    public void logout(HttpSession session, String username) {
        if (session != null) {
            sessionControlManager.removeSession(username);
            session.invalidate();
        }
    }

    @Transactional
    public void deleteUser(Long userId, String operatorUsername) {
        UserEntity operator = userRepository.findByUsername(operatorUsername)
                .orElseThrow(() -> new IllegalArgumentException("관리자를 찾을 수 없습니다."));

        if (operator.getRole() != RoleType.SUPER_ADMIN) {
            throw new SecurityException("사용자 삭제는 최고 관리자(SUPER_ADMIN)만 수행할 수 있습니다.");
        }

        UserEntity targetUser = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("대상 사용자를 찾을 수 없습니다."));

        if (operator.getId().equals(targetUser.getId())) {
            throw new IllegalArgumentException("자기 자신의 계정은 삭제할 수 없습니다.");
        }

        sessionControlManager.removeSession(targetUser.getUsername());
        userRepository.delete(targetUser);

        auditLogService.logWithContext("DELETE_USER", "User", String.valueOf(userId), operatorUsername,
                "Deleted user '" + targetUser.getUsername() + "'", null, null, null, "DELETE",
                "/api/v1/auth/users/" + userId, 200, "{\"username\":\"" + targetUser.getUsername() + "\"}", null);
    }

    @Transactional
    public void resetPassword(Long userId, String newPassword, String operatorUsername) {
        UserEntity operator = userRepository.findByUsername(operatorUsername)
                .orElseThrow(() -> new IllegalArgumentException("관리자를 찾을 수 없습니다."));

        if (operator.getRole() != RoleType.SUPER_ADMIN) {
            throw new SecurityException("비밀번호 초기화는 최고 관리자(SUPER_ADMIN)만 수행할 수 있습니다.");
        }

        UserEntity targetUser = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("대상 사용자를 찾을 수 없습니다."));

        PasswordValidator.validate(newPassword, targetUser.getUsername());

        targetUser.setPasswordHash(passwordEncoder.encode(newPassword));
        targetUser.setPasswordChangedAt(Instant.now());
        targetUser.setFailedLoginAttempts(0);
        userRepository.save(targetUser);

        sessionControlManager.removeSession(targetUser.getUsername());

        auditLogService.logWithContext("RESET_PASSWORD", "User", String.valueOf(userId), operatorUsername,
                "Password reset for user '" + targetUser.getUsername() + "'", null, null, null, "POST",
                "/api/v1/auth/users/" + userId + "/reset-password", 200, null, null);
    }

    private String extractClientIp(HttpServletRequest request) {
        String xf = request.getHeader("X-Forwarded-For");
        if (xf != null && !xf.isBlank()) {
            return xf.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
