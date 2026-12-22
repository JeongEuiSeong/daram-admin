package com.daram.admin.management.service;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.*;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.mcpkey.McpKeyRepository;
import com.daram.admin.management.repository.*;
import com.daram.admin.management.security.policy.DormancyPolicy;
import com.daram.admin.management.security.policy.PasswordHistoryService;
import com.daram.admin.management.security.policy.PasswordValidator;
import com.daram.admin.management.security.policy.TemporaryPasswordGenerator;
import com.daram.admin.management.security.project.ProjectAccessService;
import com.daram.admin.management.security.session.AttemptPurpose;
import com.daram.admin.management.security.session.SessionAttemptCounter;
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
    private final PageAccessLogRepository pageAccessLogRepository;
    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final ProjectAccessService projectAccessService;
    private final PasswordEncoder passwordEncoder;
    private final SessionControlManager sessionControlManager;
    private final AuditLogService auditLogService;
    private final Clock clock;
    private final PasswordHistoryService passwordHistoryService;
    private final TemporaryPasswordGenerator temporaryPasswordGenerator;
    private final McpKeyRepository mcpKeyRepository;
    private final SessionAttemptCounter attemptCounter;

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

        if (DormancyPolicy.isPastDormancy(user, Instant.now(clock))) {
            user.setStatus(UserStatus.DORMANT);
            userRepository.save(user);
            auditLogService.logWithContext("ACCOUNT_DORMANT_SWITCHED", "User", username, username,
                    "Switched to DORMANT due to 90 days inactivity", clientIp, userAgent, null, null, null, 403, null, null);
            throw new IllegalStateException("90일 동안 로그인하지 않아 계정이 비활성화(휴면)되었습니다. 최고 관리자에게 문의하세요.");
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

        // 임시 비밀번호는 24시간 안에만 쓸 수 있다 (비밀번호가 맞을 때만 알려준다)
        if (Boolean.TRUE.equals(user.getMustChangePassword()) && user.getTempPasswordExpiresAt() != null
                && Instant.now(clock).isAfter(user.getTempPasswordExpiresAt())) {
            auditLogService.logWithContext("LOGIN_BLOCKED_TEMP_PW_EXPIRED", "User", username, username,
                    "Expired temporary password", clientIp, userAgent, null, null, null, 403, null, null);
            throw new IllegalStateException("임시 비밀번호의 유효 시간(24시간)이 지났습니다. 최고 관리자에게 재발급을 요청하세요.");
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

        // 같은 세션에서 이 계정의 비밀번호(1단계)를 통과했는지 확인한다. 아니면 OTP 는 보지 않고 실패 횟수도 올리지 않는다.
        HttpSession preAuthSession = httpRequest.getSession(false);
        Object preAuthUsername = preAuthSession != null ? preAuthSession.getAttribute(SESSION_PRE_AUTH_USERNAME) : null;
        if (preAuthUsername == null || !preAuthUsername.equals(username)) {
            throw new IllegalArgumentException("비밀번호 확인이 필요합니다. 처음부터 다시 로그인하세요.");
        }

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

        // 정식 세션 생성 (15분 타임아웃). 로그인 전 세션 ID 를 그대로 쓰지 않도록 새로 발급한다(세션 고정 방지).
        httpRequest.changeSessionId();
        HttpSession session = httpRequest.getSession();
        session.removeAttribute(SESSION_PRE_AUTH_USERNAME);
        session.setMaxInactiveInterval(15 * 60); // 15분 세션 유휴 타임아웃

        // 같은 사용자의 동시 로그인을 인스턴스와 관계없이 순서대로 처리한다(행 잠금은 커밋까지 유지).
        // 세션 색인은 즉시 저장되므로, 잠금을 이어받은 다른 로그인은 이 세션을 보고 지운다 → 마지막 로그인 하나만 남는다.
        userRepository.findByIdForUpdate(user.getId());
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
                .projectRoles(user.getRole() == RoleType.SUPER_ADMIN
                        ? Map.of() : new TreeMap<>(projectAccessService.rolesOf(user.getId())))
                .lastLoginAt(user.getLastLoginAt())
                .mustChangePassword(Boolean.TRUE.equals(user.getMustChangePassword()))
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
        // 해제 직후 오래된 마지막 로그인 시각 때문에 다시 휴면이 되지 않도록 해제 시각부터 다시 센다
        targetUser.setReactivatedAt(Instant.now(clock));
        userRepository.save(targetUser);

        auditLogService.logWithContext("UNLOCK_USER", "User", String.valueOf(targetUserId), operatorUsername,
                String.format("User '%s' unlocked (Previous status: %s)", targetUser.getUsername(), prevStatus),
                null, null, null, "POST", "/api/v1/auth/users/" + targetUserId + "/unlock", 200,
                "{\"status\":\"" + prevStatus + "\"}", "{\"status\":\"ACTIVE\"}");
    }

    /**
     * 신규 사용자 등록 (비밀번호 복잡도 체크) + 프로젝트 멤버십을 한 트랜잭션으로 저장.
     * <ul>
     *   <li>SUPER_ADMIN 요청자: 멤버십 0개 이상. {@code superAdmin=true}면 최고관리자 계정(멤버십 없음).</li>
     *   <li>그 외 요청자: 멤버십 1개 이상, 모든 projectKey가 요청자가 OPERATOR인 ACTIVE 프로젝트여야 함.
     *       {@code superAdmin=true} 불가. 위반 시 아무것도 저장하지 않고 SecurityException.</li>
     * </ul>
     * 권한 검사는 저장 전에 모두 끝낸다(부분 생성 금지). 같은 아이디가 있으면 IllegalStateException(409).
     */
    @Transactional
    public UserEntity createUser(AuthDto.CreateUserRequest request, String operatorUsername) {
        UserEntity operator = userRepository.findByUsername(operatorUsername)
                .orElseThrow(() -> new SecurityException("요청자를 확인할 수 없습니다."));
        boolean actorIsSuper = operator.getRole() == RoleType.SUPER_ADMIN;
        List<AuthDto.MembershipRequest> memberships = request.getMemberships() != null ? request.getMemberships() : List.of();

        // 1. 권한 검사 (저장 전)
        if (request.isSuperAdmin()) {
            if (!actorIsSuper) {
                throw new SecurityException("최고관리자 계정은 최고관리자만 생성할 수 있습니다.");
            }
            if (!memberships.isEmpty()) {
                throw new IllegalArgumentException("최고관리자 계정에는 프로젝트 멤버십을 지정할 수 없습니다.");
            }
        }
        if (!actorIsSuper) {
            if (memberships.isEmpty()) {
                throw new SecurityException("사용자 등록 시 본인이 운영하는 프로젝트 역할을 1개 이상 지정해야 합니다.");
            }
            Set<String> operatorKeys = projectAccessService.operatorProjectKeys(operator.getId());
            for (AuthDto.MembershipRequest m : memberships) {
                // R12: OPERATOR 권한 부여는 최고관리자만 (부계정이 승인자가 되는 4-eyes 우회 차단)
                if (m != null && m.getRole() == ProjectRole.OPERATOR) {
                    throw new SecurityException("운영자(OPERATOR) 권한은 최고관리자만 부여할 수 있습니다.");
                }
                if (m == null || m.getProjectKey() == null || !operatorKeys.contains(m.getProjectKey())) {
                    throw new SecurityException("본인이 OPERATOR가 아닌 프로젝트에는 사용자를 등록할 수 없습니다.");
                }
            }
        }

        // 2. 입력 검증
        Set<String> seenKeys = new HashSet<>();
        for (AuthDto.MembershipRequest m : memberships) {
            if (m == null || m.getProjectKey() == null || m.getRole() == null) {
                throw new IllegalArgumentException("멤버십에는 projectKey와 role(OPERATOR/VIEWER)이 필요합니다.");
            }
            if (!seenKeys.add(m.getProjectKey())) {
                throw new IllegalArgumentException("같은 프로젝트가 중복 지정되었습니다: " + m.getProjectKey());
            }
            ProjectEntity target = projectRepository.findByProjectKey(m.getProjectKey())
                    .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 프로젝트입니다: " + m.getProjectKey()));
            if (target.getStatus() == ProjectStatus.ARCHIVED) {
                throw new IllegalArgumentException("보관(ARCHIVED)된 프로젝트에는 멤버십을 지정할 수 없습니다: " + m.getProjectKey());
            }
        }
        if (request.getUsername() == null || request.getUsername().isBlank()) {
            throw new IllegalArgumentException("아이디를 입력해주세요.");
        }
        if (userRepository.existsByUsername(request.getUsername())) {
            throw new IllegalStateException("이미 존재하는 사용자 아이디입니다.");
        }

        // 금융권 비밀번호 복잡도 엄격 검증!
        PasswordValidator.validate(request.getPassword(), request.getUsername());

        // 3. 저장 (users.role 은 표시용: SUPER_ADMIN 여부 + 운영자 여부)
        RoleType role;
        if (request.isSuperAdmin()) {
            role = RoleType.SUPER_ADMIN;
        } else if (memberships.stream().anyMatch(m -> m.getRole() == ProjectRole.OPERATOR)) {
            role = RoleType.OPERATOR;
        } else {
            role = RoleType.VIEWER;
        }
        // R9: otpSecret 은 비워 두어 최초 로그인 시 REQUIRE_OTP_SETUP(QR 등록) 흐름을 타게 한다.
        UserEntity newUser = UserEntity.builder()
                .username(request.getUsername())
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .email(request.getEmail())
                .role(role)
                .groupId(role == RoleType.SUPER_ADMIN ? 1L : 2L)
                .status(UserStatus.ACTIVE)
                .failedLoginAttempts(0)
                .otpEnabled(true)
                .passwordChangedAt(Instant.now())
                .build();

        UserEntity saved = userRepository.save(newUser);
        passwordHistoryService.record(saved.getId(), saved.getPasswordHash());
        auditLogService.log("CREATE_USER", "User", saved.getUsername(), operatorUsername,
                "New user created (role=" + role + ", memberships=" + memberships.size() + ")");
        for (AuthDto.MembershipRequest m : memberships) {
            projectMemberRepository.save(ProjectMemberEntity.builder()
                    .projectKey(m.getProjectKey()).userId(saved.getId()).projectRole(m.getRole())
                    .grantedBy(operatorUsername).build());
            auditLogService.log("GRANT_PROJECT_ROLE", "ProjectMember", m.getProjectKey() + ":" + saved.getUsername(),
                    operatorUsername, "{\"projectKey\":\"" + m.getProjectKey() + "\",\"user\":\"" + saved.getUsername()
                            + "\",\"role\":\"" + m.getRole() + "\"}");
        }
        return saved;
    }

    /** 프로젝트 범위 메뉴: 비 SUPER_ADMIN 멤버가 (읽기로) 보는 메뉴 */
    static final Set<String> PROJECT_SCOPED_MENUS = Set.of(
            "DASHBOARD", "SYSTEM_API", "FEATURE_FLAGS", "SYSTEM_POLICIES", "SECRETS",
            "DRAFT_PUBLISH", "SNAPSHOTS", "BATCH_GOVERNANCE", "MONITORING", "TEST_CONSOLE");
    static final String USER_MANAGEMENT_MENU = "USER_MANAGEMENT";

    /**
     * 사용자별 메뉴 (UI 표시용, 권한 판정에는 쓰지 않음 — 인터셉터가 매 요청 project_members 로 판정).
     * SUPER_ADMIN: 전체 메뉴. 그 외: 멤버십 0개면 빈 목록, 있으면 프로젝트 범위 메뉴 + (OPERATOR가 하나라도 있으면)
     * USER_MANAGEMENT. canWrite 는 OPERATOR가 하나라도 있으면 true (실제 쓰기 가능 여부는 projectRoles 로 판단).
     */
    public List<AuthDto.MenuPermissionDto> getMenusForUser(UserEntity user) {
        List<MenuEntity> allMenus = menuRepository.findAllByOrderByOrderNoAsc();
        if (user.getRole() == RoleType.SUPER_ADMIN) {
            return allMenus.stream().map(m -> toMenuDto(m, true)).toList();
        }
        Map<String, ProjectRole> roles = projectAccessService.rolesOf(user.getId());
        if (roles.isEmpty()) {
            return List.of();
        }
        boolean anyOperator = roles.containsValue(ProjectRole.OPERATOR);
        return allMenus.stream()
                .filter(m -> PROJECT_SCOPED_MENUS.contains(m.getMenuCode())
                        || (anyOperator && USER_MANAGEMENT_MENU.equals(m.getMenuCode())))
                .map(m -> toMenuDto(m, anyOperator))
                .toList();
    }

    private static AuthDto.MenuPermissionDto toMenuDto(MenuEntity m, boolean canWrite) {
        return AuthDto.MenuPermissionDto.builder()
                .menuCode(m.getMenuCode())
                .menuName(m.getMenuName())
                .path(m.getPath())
                .icon(m.getIcon())
                .orderNo(m.getOrderNo())
                .canRead(true)
                .canWrite(canWrite)
                .apiPatterns(m.getApiPatterns() != null ? Arrays.asList(m.getApiPatterns().split(",")) : List.of())
                .build();
    }

    /**
     * 세션 사용자 재계산: DB 기준으로 메뉴·projectRoles 를 다시 만들어 세션 값도 갱신한다.
     * 사용자가 삭제되었거나 ACTIVE 가 아니면 세션을 파기하고 empty.
     */
    @Transactional(readOnly = true)
    public Optional<AuthDto.LoginSuccessResponse> refreshSessionUser(HttpSession session) {
        if (session == null) {
            return Optional.empty();
        }
        Object current = session.getAttribute(SESSION_USER_KEY);
        if (!(current instanceof AuthDto.LoginSuccessResponse cached) || cached.getUserId() == null) {
            return Optional.empty();
        }
        Optional<UserEntity> user = userRepository.findById(cached.getUserId())
                .filter(u -> u.getStatus() == UserStatus.ACTIVE);
        if (user.isEmpty()) {
            try {
                session.invalidate();
            } catch (IllegalStateException ignored) {
                // 이미 파기됨
            }
            return Optional.empty();
        }
        AuthDto.LoginSuccessResponse refreshed = buildSessionUser(user.get());
        session.setAttribute(SESSION_USER_KEY, refreshed);
        return Optional.of(refreshed);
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

    /**
     * 사용자 목록.
     * SUPER_ADMIN: 전체 사용자 + 전체 멤버십.
     * 어느 프로젝트든 OPERATOR: 자기 운영 프로젝트에 멤버십이 있는 비 SUPER_ADMIN 사용자만, projectRoles 도 그 프로젝트로 제한.
     * 운영자 뷰의 role 은 보이는 projectRoles 에서 파생하고, 계정 단위 필드(잠금·로그인·비밀번호·그룹·OTP)는 null.
     * 그 외(VIEWER 전용·멤버십 없음): SecurityException(403).
     */
    @Transactional(readOnly = true)
    public List<AuthDto.UserSummaryDto> listUsers(String actorUsername) {
        UserEntity actor = actorUsername != null ? userRepository.findByUsername(actorUsername).orElse(null) : null;
        if (actor == null) {
            throw new SecurityException("요청자를 확인할 수 없습니다.");
        }

        List<UserEntity> users;
        List<ProjectMemberEntity> visibleMemberships;
        if (actor.getRole() == RoleType.SUPER_ADMIN) {
            users = userRepository.findAll();
            visibleMemberships = projectMemberRepository.findAll();
        } else {
            Set<String> operatorKeys = projectAccessService.operatorProjectKeys(actor.getId());
            if (operatorKeys.isEmpty()) {
                throw new SecurityException("사용자 목록은 프로젝트 OPERATOR 또는 최고관리자만 조회할 수 있습니다.");
            }
            visibleMemberships = projectMemberRepository.findByProjectKeyIn(operatorKeys);
            Set<Long> userIds = new HashSet<>();
            visibleMemberships.forEach(m -> userIds.add(m.getUserId()));
            users = userRepository.findAllById(userIds).stream()
                    .filter(u -> u.getRole() != RoleType.SUPER_ADMIN)
                    .toList();
        }

        Map<Long, Map<String, ProjectRole>> rolesByUser = new HashMap<>();
        for (ProjectMemberEntity m : visibleMemberships) {
            rolesByUser.computeIfAbsent(m.getUserId(), k -> new TreeMap<>()).put(m.getProjectKey(), m.getProjectRole());
        }
        Map<Long, String> groupNames = new HashMap<>();
        groupRepository.findAll().forEach(g -> groupNames.put(g.getId(), g.getGroupName()));

        List<AuthDto.UserSummaryDto> list = new ArrayList<>();
        if (actor.getRole() != RoleType.SUPER_ADMIN) {
            // 운영자 뷰: 전역 users.role(다른 프로젝트 역할이 드러남)과 조치할 수 없는 계정 단위 필드를 노출하지 않는다.
            for (UserEntity u : users) {
                Map<String, ProjectRole> visible = rolesByUser.getOrDefault(u.getId(), Map.of());
                list.add(AuthDto.UserSummaryDto.builder()
                        .id(u.getId())
                        .username(u.getUsername())
                        .email(u.getEmail())
                        .role(visible.containsValue(ProjectRole.OPERATOR) ? RoleType.OPERATOR : RoleType.VIEWER)
                        .status(u.getStatus())
                        .createdAt(u.getCreatedAt())
                        .projectRoles(visible)
                        .build());
            }
            list.sort(Comparator.comparing(AuthDto.UserSummaryDto::getUsername));
            return list;
        }
        Map<Long, Long> mcpKeyCounts = new HashMap<>();
        mcpKeyRepository.countUsableByUser(Instant.now(clock)).forEach(c -> mcpKeyCounts.put(c.getUserId(), c.getKeyCount()));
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
                    .projectRoles(rolesByUser.getOrDefault(u.getId(), Map.of()))
                    .activeMcpKeyCount(mcpKeyCounts.getOrDefault(u.getId(), 0L))
                    .build());
        }
        list.sort(Comparator.comparing(AuthDto.UserSummaryDto::getUsername));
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

        // 키 발급과 같은 행을 잠가, 키 수를 센 뒤 새 키가 끼어들지 못하게 한다.
        UserEntity targetUser = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new IllegalArgumentException("대상 사용자를 찾을 수 없습니다."));

        if (operator.getId().equals(targetUser.getId())) {
            throw new IllegalArgumentException("자기 자신의 계정은 삭제할 수 없습니다.");
        }

        // 키는 사용자 삭제 시 DB 가 함께 지우므로(ON DELETE CASCADE) 지우기 전에 센다.
        long mcpKeyCount = mcpKeyRepository.countByUserId(userId);
        sessionControlManager.forceExpireUser(targetUser.getUsername()); // 모든 인스턴스의 그 사용자 세션을 즉시 끊는다
        userRepository.delete(targetUser);
        if (mcpKeyCount > 0) {
            auditLogService.log("MCP_KEYS_DELETED_WITH_USER", "User", String.valueOf(userId), operatorUsername,
                    "{\"keyCount\":" + mcpKeyCount + "}");
        }

        auditLogService.logWithContext("DELETE_USER", "User", String.valueOf(userId), operatorUsername,
                "Deleted user '" + targetUser.getUsername() + "'", null, null, null, "DELETE",
                "/api/v1/auth/users/" + userId, 200, "{\"username\":\"" + targetUser.getUsername() + "\"}", null);
    }

    /**
     * 임시 비밀번호 발급 (최고 관리자 전용, 본인 제외). 서버가 만든 값을 한 번만 돌려주고 해시만 저장한다.
     * 대상은 24시간 안에 이 값으로 로그인해 비밀번호를 바꿔야 하며, 기존 세션은 즉시 끊긴다.
     * 잠김·휴면 상태는 바꾸지 않는다(해제는 별도 기능).
     */
    @Transactional
    public String issueTemporaryPassword(Long userId, String operatorUsername) {
        UserEntity targetUser = requireOtherUserBySuperAdmin(userId, operatorUsername, "임시 비밀번호 발급");

        String temporary;
        do {
            temporary = temporaryPasswordGenerator.generate();
        } while (temporary.toLowerCase().contains(targetUser.getUsername().toLowerCase()));
        passwordHistoryService.assertNotReused(targetUser, temporary);

        applyNewPassword(targetUser, passwordEncoder.encode(temporary), true);
        sessionControlManager.forceExpireUser(targetUser.getUsername());

        auditLogService.logWithContext("ISSUE_TEMP_PASSWORD", "User", String.valueOf(userId), operatorUsername,
                "Temporary password issued for user '" + targetUser.getUsername() + "' (valid 24h, change required)",
                null, null, null, "POST", "/api/v1/auth/users/" + userId + "/reset-password", 200, null, null);
        return temporary;
    }

    /**
     * 관리자 OTP 초기화 (최고 관리자 전용, 본인 제외). 휴대폰 분실 등으로 OTP 를 쓸 수 없는 사용자를 위해
     * 등록된 시크릿을 지운다. 다음 로그인 때 최초 등록 흐름(QR)으로 다시 등록한다.
     */
    @Transactional
    public void resetOtp(Long userId, String operatorUsername) {
        UserEntity targetUser = requireOtherUserBySuperAdmin(userId, operatorUsername, "OTP 초기화");
        targetUser.setOtpSecret(null);
        targetUser.setLastOtpCode(null);
        targetUser.setLastOtpAt(null);
        userRepository.save(targetUser);
        sessionControlManager.forceExpireUser(targetUser.getUsername());

        auditLogService.logWithContext("RESET_OTP", "User", String.valueOf(userId), operatorUsername,
                "OTP registration cleared for user '" + targetUser.getUsername() + "'",
                null, null, null, "POST", "/api/v1/auth/users/" + userId + "/reset-otp", 200, null, null);
    }

    private UserEntity requireOtherUserBySuperAdmin(Long userId, String operatorUsername, String actionLabel) {
        UserEntity operator = userRepository.findByUsername(operatorUsername)
                .orElseThrow(() -> new IllegalArgumentException("관리자를 찾을 수 없습니다."));
        if (operator.getRole() != RoleType.SUPER_ADMIN) {
            throw new SecurityException(actionLabel + "는 최고 관리자(SUPER_ADMIN)만 수행할 수 있습니다.");
        }
        UserEntity targetUser = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("대상 사용자를 찾을 수 없습니다."));
        if (targetUser.getId().equals(operator.getId())) {
            throw new IllegalArgumentException("본인 계정은 왼쪽 아래 '내 정보'에서 변경하세요.");
        }
        return targetUser;
    }

    /** 내 정보 (왼쪽 하단 "내 정보" 팝업) */
    @Transactional(readOnly = true)
    public AuthDto.MyProfileResponse getMyProfile(String username) {
        UserEntity user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));
        return AuthDto.MyProfileResponse.builder()
                .username(user.getUsername())
                .email(user.getEmail())
                .role(user.getRole())
                .lastLoginAt(user.getLastLoginAt())
                .passwordChangedAt(user.getPasswordChangedAt())
                .mustChangePassword(Boolean.TRUE.equals(user.getMustChangePassword()))
                .build();
    }

    /**
     * 내 비밀번호 변경. 현재 비밀번호를 확인하고(틀리면 로그인 실패 횟수에 합산, 5회 잠금),
     * 복잡도와 최근 5개 재사용 금지를 검사한다. 성공하면 세션 ID 를 새로 발급하고 임시 비밀번호 상태를 푼다.
     */
    @Transactional(noRollbackFor = {IllegalArgumentException.class, IllegalStateException.class})
    public void changeMyPassword(String username, AuthDto.ChangePasswordRequest request, HttpServletRequest httpRequest) {
        UserEntity user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));
        String clientIp = extractClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        verifyCurrentPassword(user, request.getCurrentPassword(), clientIp, userAgent, "PASSWORD_CHANGE");
        resetFailedAttempts(user); // 현재 비밀번호가 맞으면 실패 횟수를 초기화 (새 비밀번호가 거부돼도 유지)

        String newPassword = request.getNewPassword();
        PasswordValidator.validate(newPassword, username);
        passwordHistoryService.assertNotReused(user, newPassword);

        applyNewPassword(user, passwordEncoder.encode(newPassword), false);

        httpRequest.changeSessionId();
        HttpSession session = httpRequest.getSession();
        userRepository.findByIdForUpdate(user.getId()); // 로그인 완료와 같은 직렬화(위 verifyOtpAndCompleteLogin 참고)
        sessionControlManager.registerSession(username, session);
        session.setAttribute(SESSION_USER_KEY, buildSessionUser(user));

        auditLogService.logWithContext("PASSWORD_CHANGED", "User", username, username,
                "User changed own password", clientIp, userAgent, null, "POST", "/api/v1/auth/me/password", 200, null, null);
    }

    /**
     * 본인 확인용 현재 비밀번호 검사. 틀리면 로그인 실패 횟수를 올리고 5회째 계정을 잠그며 세션을 끊는다.
     */
    private void verifyCurrentPassword(UserEntity user, String currentPassword, String clientIp, String userAgent, String action) {
        if (currentPassword != null && passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            return;
        }
        int attempts = user.getFailedLoginAttempts() + 1;
        user.setFailedLoginAttempts(attempts);
        if (attempts >= 5) {
            user.setStatus(UserStatus.LOCKED);
            user.setLockedAt(Instant.now(clock));
            userRepository.save(user);
            sessionControlManager.forceExpireUser(user.getUsername());
            auditLogService.logWithContext(action + "_LOCKED", "User", user.getUsername(), user.getUsername(),
                    "Account locked due to 5 wrong current passwords", clientIp, userAgent, null, null, null, 403, null, null);
            throw new IllegalStateException("현재 비밀번호 5회 연속 오류로 계정이 잠겼습니다. 최고 관리자에게 해제를 요청하세요.");
        }
        userRepository.save(user);
        auditLogService.logWithContext(action + "_FAILED_CURRENT_PW", "User", user.getUsername(), user.getUsername(),
                "Wrong current password: " + attempts + "/5", clientIp, userAgent, null, null, null, 401, null, null);
        throw new IllegalArgumentException(String.format("현재 비밀번호가 올바르지 않습니다. (연속 실패: %d/5회)", attempts));
    }

    private void resetFailedAttempts(UserEntity user) {
        if (user.getFailedLoginAttempts() != 0) {
            user.setFailedLoginAttempts(0);
            userRepository.save(user);
        }
    }

    /** 새 비밀번호 해시를 저장하고 이력에 남긴다. temporary 면 다음 로그인 때 변경을 강제한다(24시간 유효). */
    private void applyNewPassword(UserEntity user, String passwordHash, boolean temporary) {
        Instant now = Instant.now(clock);
        // 이력이 없던 계정(마이그레이션 이후 이력 없이 만들어진 계정)은 바꾸기 전 비밀번호도 이력에 남긴다
        passwordHistoryService.recordIfAbsent(user.getId(), user.getPasswordHash());
        user.setPasswordHash(passwordHash);
        user.setPasswordChangedAt(now);
        user.setFailedLoginAttempts(0);
        user.setMustChangePassword(temporary);
        user.setTempPasswordExpiresAt(temporary ? now.plus(TEMP_PASSWORD_VALIDITY) : null);
        userRepository.save(user);
        passwordHistoryService.record(user.getId(), passwordHash);
    }

    /** OTP 재발급 중인 새 시크릿 (확인 전까지 기존 OTP 유지) */
    public static final String SESSION_PENDING_OTP_SECRET = "PENDING_OTP_SECRET";
    public static final String SESSION_PENDING_OTP_CREATED_AT = "PENDING_OTP_CREATED_AT";
    static final Duration PENDING_OTP_VALIDITY = Duration.ofMinutes(10);
    private static final int PENDING_OTP_MAX_FAILURES = 5;

    /**
     * OTP 재발급 1단계. 현재 비밀번호(틀리면 잠금 횟수 합산)와 지금 OTP 로 본인을 확인한 뒤,
     * 새 시크릿을 세션에만 보관하고 QR 용 주소를 돌려준다. DB 의 OTP 는 아직 바꾸지 않는다.
     */
    @Transactional(noRollbackFor = {IllegalArgumentException.class, IllegalStateException.class})
    public AuthDto.OtpReissueStartResponse startOtpReissue(String username, AuthDto.OtpReissueStartRequest request,
                                                           HttpServletRequest httpRequest) {
        UserEntity user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));
        String clientIp = extractClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        verifyCurrentPassword(user, request.getCurrentPassword(), clientIp, userAgent, "OTP_REISSUE");
        if (!verifyOtpForReauth(username, request.getOtpCode())) {
            // OTP 오류도 로그인 실패 횟수에 합산한다. 아니면 비밀번호를 아는 세션 탈취자가 OTP 를 무제한 추측해 자기 OTP 를 등록할 수 있다
            int attempts = user.getFailedLoginAttempts() + 1;
            user.setFailedLoginAttempts(attempts);
            if (attempts >= 5) {
                user.setStatus(UserStatus.LOCKED);
                user.setLockedAt(Instant.now(clock));
                userRepository.save(user);
                sessionControlManager.forceExpireUser(username);
                auditLogService.logWithContext("OTP_REISSUE_LOCKED", "User", username, username,
                        "Account locked due to 5 wrong OTP codes during OTP reissue", clientIp, userAgent, null, null, null, 403, null, null);
                throw new IllegalStateException("OTP 5회 연속 오류로 계정이 잠겼습니다. 최고 관리자에게 해제를 요청하세요.");
            }
            userRepository.save(user);
            auditLogService.logWithContext("OTP_REISSUE_FAILED_OTP", "User", username, username,
                    "Wrong OTP during reissue: " + attempts + "/5", clientIp, userAgent, null, null, null, 401, null, null);
            throw new IllegalArgumentException(String.format("현재 OTP 번호가 올바르지 않습니다. (연속 실패: %d/5회)", attempts));
        }

        // 비밀번호와 OTP 가 모두 맞을 때만 초기화한다. 비밀번호만 맞아도 초기화하면 OTP 오류가 5회에 닿지 않아 무제한 추측이 가능해진다
        resetFailedAttempts(user);

        String newSecret = TotpUtil.generateSecretKey();
        HttpSession session = httpRequest.getSession();
        session.setAttribute(SESSION_PENDING_OTP_SECRET, newSecret);
        session.setAttribute(SESSION_PENDING_OTP_CREATED_AT, Instant.now(clock));
        // 확인 실패 횟수는 세션 속성이 아니라 DB 에 둔다(pod 여러 대가 같은 세션을 공유해도 정확히 센다).
        attemptCounter.clear(session.getId(), AttemptPurpose.OTP_REISSUE);

        auditLogService.logWithContext("OTP_REISSUE_STARTED", "User", username, username,
                "OTP reissue started (pending confirmation)", clientIp, userAgent, null, "POST", "/api/v1/auth/me/otp/start", 200, null, null);
        return AuthDto.OtpReissueStartResponse.builder()
                .otpSecret(newSecret)
                .otpAuthUrl(TotpUtil.getOtpAuthUrl("DaramAdmin", username, newSecret))
                .build();
    }

    /**
     * OTP 재발급 2단계. 새 앱에 표시된 번호가 맞을 때만 시크릿을 교체한다.
     * 10분이 지나거나 5번 틀리면 대기값을 버리고 처음부터 다시 하게 한다.
     */
    @Transactional
    public void confirmOtpReissue(String username, String otpCode, HttpServletRequest httpRequest) {
        HttpSession session = httpRequest.getSession(false);
        String pending = session != null ? (String) session.getAttribute(SESSION_PENDING_OTP_SECRET) : null;
        Instant createdAt = session != null ? (Instant) session.getAttribute(SESSION_PENDING_OTP_CREATED_AT) : null;
        if (pending == null || createdAt == null
                || Duration.between(createdAt, Instant.now(clock)).compareTo(PENDING_OTP_VALIDITY) > 0) {
            clearPendingOtp(session);
            throw new IllegalStateException("OTP 재발급 시간이 지났습니다. 처음부터 다시 진행하세요.");
        }
        // 검증 전에 시도를 DB 에서 원자적으로 예약한다: 병렬 요청이 몇 개든, 어느 pod 로 가든 새 OTP 번호 검증은 최대 5회.
        String sessionId = session.getId();
        int attempt = attemptCounter.reserveAttempt(sessionId, AttemptPurpose.OTP_REISSUE, PENDING_OTP_MAX_FAILURES);
        if (attempt == 0) {
            clearPendingOtp(session);
            throw new IllegalArgumentException("새 OTP 번호를 5번 틀렸습니다. 처음부터 다시 진행하세요.");
        }
        if (!TotpUtil.verifyCode(pending, otpCode)) {
            auditLogService.logIsolated("OTP_REISSUE_CONFIRM_FAILED", "User", username, username,
                    "{\"attempt\":" + attempt + ",\"max\":" + PENDING_OTP_MAX_FAILURES + "}");
            if (attempt >= PENDING_OTP_MAX_FAILURES) {
                // 횟수 행은 남겨 둔다(한도 상태 유지): 대기값을 이미 읽은 병렬 요청도 예약에 실패한다. 다음 시작 때 지운다.
                clearPendingOtp(session);
                throw new IllegalArgumentException("새 OTP 번호를 5번 틀렸습니다. 처음부터 다시 진행하세요.");
            }
            throw new IllegalArgumentException(String.format("새 OTP 번호가 올바르지 않습니다. (%d/5회)", attempt));
        }

        UserEntity user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));
        user.setOtpSecret(pending);
        user.setOtpEnabled(true);
        recordOtpUse(user, otpCode);
        userRepository.save(user);
        clearPendingOtp(session);
        attemptCounter.clear(sessionId, AttemptPurpose.OTP_REISSUE);

        auditLogService.logWithContext("OTP_REISSUED", "User", username, username,
                "OTP secret replaced after confirmation", extractClientIp(httpRequest), httpRequest.getHeader("User-Agent"),
                null, "POST", "/api/v1/auth/me/otp/confirm", 200, null, null);
    }

    private void clearPendingOtp(HttpSession session) {
        if (session != null) {
            session.removeAttribute(SESSION_PENDING_OTP_SECRET);
            session.removeAttribute(SESSION_PENDING_OTP_CREATED_AT);
        }
    }

    /** 임시 비밀번호 유효 시간 */
    static final Duration TEMP_PASSWORD_VALIDITY = Duration.ofHours(24);

    private String extractClientIp(HttpServletRequest request) {
        String xf = request.getHeader("X-Forwarded-For");
        if (xf != null && !xf.isBlank()) {
            return xf.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
