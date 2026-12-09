package com.daram.admin.management.controller;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.dto.ProjectDto.CreateProjectRequest;
import com.daram.admin.management.dto.ProjectDto.DeleteProjectRequest;
import com.daram.admin.management.dto.ProjectDto.UpdateProjectRequest;
import com.daram.admin.management.security.SessionUsers;
import com.daram.admin.management.security.project.ProjectAgnostic;
import com.daram.admin.management.service.ProjectAdminService;
import com.daram.admin.management.service.ReauthOtpException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.WebUtils;

import java.util.Map;
import java.util.function.Supplier;

/**
 * 프로젝트 관리 API (최고관리자 전용). 인터셉터가 /api/v1/admin/** 를 SUPER_ADMIN 으로 제한하지만,
 * 방어 심층화를 위해 컨트롤러에서도 역할을 재확인한다.
 */
@RestController
@ProjectAgnostic
@RequestMapping("/api/v1/admin/projects")
@RequiredArgsConstructor
public class ProjectAdminController {

    private static final String REAUTH_GUARD_ATTR = "REAUTH_OTP_GUARD";

    private final ProjectAdminService projectAdminService;
    private final AuditLogService auditLogService;

    @GetMapping
    public ResponseEntity<?> list(HttpServletRequest http) {
        return guarded(http, () -> ResponseEntity.ok(projectAdminService.list()));
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody CreateProjectRequest request, HttpServletRequest http) {
        return guarded(http, () -> ResponseEntity.ok(projectAdminService.create(request, SessionUsers.currentUsername(http))));
    }

    @PutMapping("/{projectKey}")
    public ResponseEntity<?> update(@PathVariable("projectKey") String projectKey,
                                    @RequestBody UpdateProjectRequest request, HttpServletRequest http) {
        return guarded(http, () -> ResponseEntity.ok(
                projectAdminService.update(projectKey, request, SessionUsers.currentUsername(http))));
    }

    @PostMapping("/{projectKey}/archive")
    public ResponseEntity<?> archive(@PathVariable("projectKey") String projectKey, HttpServletRequest http) {
        return guarded(http, () -> {
            projectAdminService.archive(projectKey, SessionUsers.currentUsername(http));
            return ResponseEntity.ok(Map.of("status", "ARCHIVED"));
        });
    }

    @PostMapping("/{projectKey}/restore")
    public ResponseEntity<?> restore(@PathVariable("projectKey") String projectKey, HttpServletRequest http) {
        return guarded(http, () -> {
            projectAdminService.restore(projectKey, SessionUsers.currentUsername(http));
            return ResponseEntity.ok(Map.of("status", "ACTIVE"));
        });
    }

    @GetMapping("/{projectKey}/deletion-preview")
    public ResponseEntity<?> deletionPreview(@PathVariable("projectKey") String projectKey, HttpServletRequest http) {
        return guarded(http, () -> ResponseEntity.ok(projectAdminService.previewDeletion(projectKey)));
    }

    @DeleteMapping("/{projectKey}")
    public ResponseEntity<?> delete(@PathVariable("projectKey") String projectKey,
                                    @RequestBody DeleteProjectRequest request, HttpServletRequest http) {
        return guarded(http, () -> {
            String username = SessionUsers.currentUsername(http);
            ReauthGuard guard;
            try {
                guard = reauthGuard(http.getSession(false));
            } catch (IllegalStateException e) {
                // 동시 요청으로 세션이 이미 파기됨
                return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "세션이 만료되었습니다. 다시 로그인하세요.");
            }
            // OTP 검증 시도를 검증 전에 원자적으로 예약한다: 병렬 요청이 몇 개든 세션당 검증은 최대 5회.
            if (!guard.reserve()) {
                return error(HttpStatus.LOCKED, "REAUTH_OTP_LOCKOUT", "재인증 OTP 시도 한도를 초과했습니다. 다시 로그인하세요.");
            }
            try {
                Map<String, Long> deleted = projectAdminService.deletePermanently(projectKey, request, username);
                guard.reset();
                return ResponseEntity.ok(Map.of("deleted", deleted));
            } catch (ReauthOtpException e) {
                // 예약 소진(OTP 실패로 확정). 한도 도달 시 정확히 한 번만 감사 로그 + 세션 파기.
                if (guard.lockIfExhausted()) {
                    auditLogService.logIsolated("REAUTH_OTP_LOCKOUT", "Project", projectKey, username,
                            "{\"reason\":\"재인증 OTP " + ReauthGuard.MAX_ATTEMPTS + "회 연속 실패, 세션 파기\"}");
                    try {
                        http.getSession(false).invalidate();
                    } catch (IllegalStateException | NullPointerException ignored) {
                        // 이미 파기됨
                    }
                    return error(HttpStatus.LOCKED, "REAUTH_OTP_LOCKOUT",
                            "재인증 OTP 5회 연속 실패로 세션이 종료되었습니다. 다시 로그인하세요.");
                }
                return error(HttpStatus.CONFLICT, "CONFLICT", e.getMessage());
            } catch (RuntimeException e) {
                // 확인 키/전제 조건 등 OTP 검증 이전 거부: 예약한 시도를 소모하지 않는다.
                guard.release();
                throw e;
            }
        });
    }

    private static ReauthGuard reauthGuard(HttpSession session) {
        if (session == null) {
            throw new IllegalStateException("세션 없음");
        }
        synchronized (WebUtils.getSessionMutex(session)) {
            Object existing = session.getAttribute(REAUTH_GUARD_ATTR);
            if (existing instanceof ReauthGuard g) {
                return g;
            }
            ReauthGuard created = new ReauthGuard();
            session.setAttribute(REAUTH_GUARD_ATTR, created);
            return created;
        }
    }

    /**
     * 세션 단위 재인증 OTP 시도 한도(5회). 모든 상태 전이가 synchronized 라 병렬 요청에서도 원자적이다.
     * 세션 단위로 충분한 이유: 재로그인하려면 비밀번호+OTP(자체 5회 잠금)를 다시 통과해야 하므로 우회할 수 없다.
     */
    static final class ReauthGuard {
        static final int MAX_ATTEMPTS = ProjectAdminService.MAX_REAUTH_OTP_FAILURES;
        private int count;
        private boolean locked;

        synchronized boolean reserve() {
            if (locked || count >= MAX_ATTEMPTS) {
                return false;
            }
            count++;
            return true;
        }

        synchronized void release() {
            if (count > 0) {
                count--;
            }
        }

        synchronized void reset() {
            count = 0;
        }

        /** 한도에 도달했고 아직 잠기지 않았다면 잠그고 true (정확히 한 번). */
        synchronized boolean lockIfExhausted() {
            if (count >= MAX_ATTEMPTS && !locked) {
                locked = true;
                return true;
            }
            return false;
        }
    }

    /** SUPER_ADMIN 재확인 + 예외 매핑: IllegalArgumentException → 400, IllegalStateException → 409. */
    private ResponseEntity<?> guarded(HttpServletRequest http, Supplier<ResponseEntity<?>> action) {
        try {
            if (SessionUsers.current(http).getRole() != RoleType.SUPER_ADMIN) {
                return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "최고관리자 전용 API 입니다.");
            }
        } catch (IllegalStateException | NullPointerException e) {
            return unauthorized(); // 세션 없음/동시 요청으로 파기됨
        }
        try {
            return action.get();
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", e.getMessage());
        } catch (IllegalStateException e) {
            // 실행 중 세션이 파기된 경우(동시 요청)는 409 가 아니라 401
            return sessionGone(http) ? unauthorized() : error(HttpStatus.CONFLICT, "CONFLICT", e.getMessage());
        }
    }

    private static boolean sessionGone(HttpServletRequest http) {
        try {
            SessionUsers.current(http);
            return false;
        } catch (IllegalStateException | NullPointerException e) {
            return true;
        }
    }

    private static ResponseEntity<?> unauthorized() {
        return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "로그인이 필요하거나 세션(15분 유휴)이 만료되었습니다.");
    }

    private static ResponseEntity<?> error(HttpStatus status, String error, String message) {
        return ResponseEntity.status(status).body(Map.of("status", status.value(), "error", error, "message", message));
    }
}
