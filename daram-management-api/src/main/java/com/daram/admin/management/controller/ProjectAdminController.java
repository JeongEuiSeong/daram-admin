package com.daram.admin.management.controller;

import com.daram.admin.common.enums.RoleType;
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

    private final ProjectAdminService projectAdminService;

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
        return guarded(http, () -> ResponseEntity.ok(Map.of("deleted",
                projectAdminService.deletePermanently(projectKey, request, SessionUsers.currentUsername(http)))));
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
