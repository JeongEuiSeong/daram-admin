package com.daram.admin.management.controller;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.service.ReauthOtpException;
import jakarta.servlet.http.HttpSession;
import com.daram.admin.management.dto.ProjectDto.CreateProjectRequest;
import com.daram.admin.management.dto.ProjectDto.DeleteProjectRequest;
import com.daram.admin.management.dto.ProjectDto.UpdateProjectRequest;
import com.daram.admin.management.security.SessionUsers;
import com.daram.admin.management.security.project.ProjectAgnostic;
import com.daram.admin.management.service.ProjectAdminService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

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

    private static final String REAUTH_FAILURES_ATTR = "REAUTH_OTP_FAILURES";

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
            try {
                Map<String, Long> deleted = projectAdminService.deletePermanently(projectKey, request, username);
                http.getSession().removeAttribute(REAUTH_FAILURES_ATTR);
                return ResponseEntity.ok(Map.of("deleted", deleted));
            } catch (ReauthOtpException e) {
                return onReauthOtpFailure(http, projectKey, username, e);
            }
        });
    }

    /**
     * 재인증 OTP 연속 실패를 세션 단위로 집계한다(성공 시 초기화). 5회째에 세션을 파기해 전체 재로그인
     * (비밀번호+OTP, 자체 5회 잠금)을 강제한다. 계정은 잠그지 않는다. 감사 로그는 REQUIRES_NEW 로 남긴다.
     * 세션 단위로 충분한 이유: 공격자가 재로그인하려면 비밀번호와 OTP 를 다시 통과해야 하므로 카운터를 우회할 수 없다.
     */
    private ResponseEntity<?> onReauthOtpFailure(HttpServletRequest http, String projectKey, String username,
                                                 ReauthOtpException e) {
        HttpSession session = http.getSession();
        Object prev = session.getAttribute(REAUTH_FAILURES_ATTR);
        int failures = (prev instanceof Integer i ? i : 0) + 1;
        if (failures < ProjectAdminService.MAX_REAUTH_OTP_FAILURES) {
            session.setAttribute(REAUTH_FAILURES_ATTR, failures);
            return error(HttpStatus.CONFLICT, "CONFLICT", e.getMessage());
        }
        auditLogService.logIsolated("REAUTH_OTP_LOCKOUT", "Project", projectKey, username,
                "{\"reason\":\"재인증 OTP " + failures + "회 연속 실패, 세션 파기\"}");
        session.invalidate();
        return error(HttpStatus.LOCKED, "REAUTH_OTP_LOCKOUT",
                "재인증 OTP 5회 연속 실패로 세션이 종료되었습니다. 다시 로그인하세요.");
    }

    /** SUPER_ADMIN 재확인 + 예외 매핑: IllegalArgumentException → 400, IllegalStateException → 409. */
    private ResponseEntity<?> guarded(HttpServletRequest http, Supplier<ResponseEntity<?>> action) {
        if (SessionUsers.current(http).getRole() != RoleType.SUPER_ADMIN) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "최고관리자 전용 API 입니다.");
        }
        try {
            return action.get();
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", e.getMessage());
        } catch (IllegalStateException e) {
            return error(HttpStatus.CONFLICT, "CONFLICT", e.getMessage());
        }
    }

    private static ResponseEntity<?> error(HttpStatus status, String error, String message) {
        return ResponseEntity.status(status).body(Map.of("status", status.value(), "error", error, "message", message));
    }
}
