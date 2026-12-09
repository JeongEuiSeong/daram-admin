package com.daram.admin.management.controller;

import com.daram.admin.management.domain.PageAccessLogEntity;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.domain.UserGroupEntity;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.repository.PageAccessLogRepository;
import com.daram.admin.management.security.project.ProjectAgnostic;
import com.daram.admin.management.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 인증·계정 관리 API. 프로젝트와 무관(@ProjectAgnostic)하며, 비 SUPER_ADMIN은 인터셉터의 전역 허용 목록
 * (session/logout/page-access, users GET·POST)만 호출할 수 있다. 로그인/TOTP 경로는 공개 경로.
 */
@RestController
@ProjectAgnostic
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
@Slf4j
public class AuthController {

    private final AuthService authService;
    private final PageAccessLogRepository pageAccessLogRepository;

    /**
     * 1단계 로그인: ID & 패스워드 검증
     */
    @PostMapping("/login/step1")
    public ResponseEntity<?> loginStep1(@RequestBody AuthDto.LoginRequest request, HttpServletRequest httpRequest) {
        try {
            AuthDto.Step1Response response = authService.loginStep1(request, httpRequest);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        }
    }

    /**
     * 2단계 로그인: Google OTP (TOTP) 검증 및 세션 쿠키 발급
     */
    @PostMapping("/login/step2")
    public ResponseEntity<?> loginStep2(@RequestBody AuthDto.TotpVerifyRequest request, HttpServletRequest httpRequest) {
        try {
            AuthDto.LoginSuccessResponse response = authService.verifyOtpAndCompleteLogin(request, httpRequest);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        }
    }

    /**
     * 현재 로그인 세션 확인
     */
    @GetMapping("/session")
    public ResponseEntity<?> getCurrentSession(HttpSession session) {
        if (session == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        AuthDto.LoginSuccessResponse user = (AuthDto.LoginSuccessResponse) session.getAttribute(AuthService.SESSION_USER_KEY);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(user);
    }

    /**
     * 로그아웃
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpSession session) {
        String username = null;
        if (session != null) {
            AuthDto.LoginSuccessResponse user = (AuthDto.LoginSuccessResponse) session.getAttribute(AuthService.SESSION_USER_KEY);
            if (user != null) username = user.getUsername();
            authService.logout(session, username);
        }
        return ResponseEntity.ok().build();
    }

    /**
     * 화면 접근 감사 로그 기록
     */
    @PostMapping("/page-access")
    public ResponseEntity<Void> logPageAccess(@RequestBody AuthDto.PageAccessLogRequest request,
                                              HttpServletRequest httpRequest,
                                              HttpSession session) {
        String username = "ANONYMOUS";
        if (session != null) {
            AuthDto.LoginSuccessResponse user = (AuthDto.LoginSuccessResponse) session.getAttribute(AuthService.SESSION_USER_KEY);
            if (user != null) username = user.getUsername();
        }
        authService.recordPageAccess(username, request.getMenuCode(), request.getPath(), httpRequest);
        return ResponseEntity.ok().build();
    }

    /**
     * 최고 관리자의 계정 잠금 해제 (Unlock)
     */
    @PostMapping("/users/{userId}/unlock")
    public ResponseEntity<?> unlockUser(@PathVariable("userId") Long userId, HttpSession session) {
        AuthDto.LoginSuccessResponse operator = getOperator(session);
        try {
            authService.unlockUser(userId, operator.getUsername());
            return ResponseEntity.ok(Map.of("success", true, "message", "계정 잠금이 안전하게 해제되었습니다."));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    /**
     * 사용자 목록 조회
     */
    @GetMapping("/users")
    public ResponseEntity<List<AuthDto.UserSummaryDto>> listUsers() {
        return ResponseEntity.ok(authService.listUsers());
    }

    /**
     * 신규 사용자 등록 (비밀번호 복잡도 검증)
     */
    @PostMapping("/users")
    public ResponseEntity<?> createUser(@RequestBody AuthDto.CreateUserRequest request, HttpSession session) {
        AuthDto.LoginSuccessResponse operator = getOperator(session);
        try {
            UserEntity user = authService.createUser(request, operator.getUsername());
            return ResponseEntity.ok(Map.of("success", true, "userId", user.getId(), "username", user.getUsername()));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    /**
     * 사용자 권한 그룹 변경
     */
    @PutMapping("/users/{userId}/group")
    public ResponseEntity<?> updateUserGroup(@PathVariable("userId") Long userId,
                                             @RequestBody AuthDto.UpdateUserGroupRequest request,
                                             HttpSession session) {
        AuthDto.LoginSuccessResponse operator = getOperator(session);
        try {
            authService.updateUserGroup(userId, request.getGroupId(), operator.getUsername());
            return ResponseEntity.ok(Map.of("success", true, "message", "사용자 권한 그룹이 변경되었습니다."));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    /**
     * 사용자 삭제 (최고 관리자 전용)
     */
    @DeleteMapping("/users/{userId}")
    public ResponseEntity<?> deleteUser(@PathVariable("userId") Long userId, HttpSession session) {
        AuthDto.LoginSuccessResponse operator = getOperator(session);
        try {
            authService.deleteUser(userId, operator.getUsername());
            return ResponseEntity.ok(Map.of("success", true, "message", "사용자가 성공적으로 삭제되었습니다."));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    /**
     * 비밀번호 재설정 (최고 관리자 전용)
     */
    @PostMapping("/users/{userId}/reset-password")
    public ResponseEntity<?> resetPassword(@PathVariable("userId") Long userId,
                                           @RequestBody Map<String, String> body,
                                           HttpSession session) {
        AuthDto.LoginSuccessResponse operator = getOperator(session);
        String newPassword = body != null ? body.get("newPassword") : null;
        if (newPassword == null || newPassword.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "새 비밀번호를 입력해주세요."));
        }
        try {
            authService.resetPassword(userId, newPassword, operator.getUsername());
            return ResponseEntity.ok(Map.of("success", true, "message", "비밀번호가 성공적으로 재설정되었습니다."));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    /**
     * 권한 그룹 목록 조회
     */
    @GetMapping("/groups")
    public ResponseEntity<List<UserGroupEntity>> listGroups() {
        return ResponseEntity.ok(authService.listGroups());
    }

    /**
     * 화면 접근 로그 페이징 조회
     */
    @GetMapping("/page-access-logs")
    public ResponseEntity<Page<PageAccessLogEntity>> listPageAccessLogs(
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return ResponseEntity.ok(pageAccessLogRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(page, size)));
    }

    private AuthDto.LoginSuccessResponse getOperator(HttpSession session) {
        if (session == null) {
            throw new SecurityException("로그인이 필요합니다.");
        }
        AuthDto.LoginSuccessResponse user = (AuthDto.LoginSuccessResponse) session.getAttribute(AuthService.SESSION_USER_KEY);
        if (user == null) {
            throw new SecurityException("로그인이 필요합니다.");
        }
        return user;
    }
}
