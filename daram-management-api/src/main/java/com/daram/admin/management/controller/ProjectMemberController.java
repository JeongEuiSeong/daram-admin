package com.daram.admin.management.controller;

import com.daram.admin.management.dto.ProjectMemberDto.AddMemberRequest;
import com.daram.admin.management.dto.ProjectMemberDto.ChangeRoleRequest;
import com.daram.admin.management.security.SessionUsers;
import com.daram.admin.management.service.ProjectMemberService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Supplier;

/**
 * 프로젝트 멤버 관리 API. 경로의 {projectKey}로 인터셉터가 멤버십을 검사(쓰기 → OPERATOR)하고,
 * 서비스가 읽기 포함 전 API에 대해 OPERATOR/SUPER_ADMIN, 자기 자신·SUPER_ADMIN 대상 금지,
 * 마지막 OPERATOR 보호를 다시 검사한다.
 * 예외 매핑: SecurityException → 403, NoSuchElementException → 404, IllegalArgumentException → 400,
 * IllegalStateException → 409.
 */
@RestController
@RequestMapping("/api/v1/projects/{projectKey}/members")
@RequiredArgsConstructor
public class ProjectMemberController {

    private final ProjectMemberService memberService;

    @GetMapping
    public ResponseEntity<?> list(@PathVariable("projectKey") String projectKey, HttpServletRequest http) {
        return handle(() -> ResponseEntity.ok(memberService.list(projectKey, SessionUsers.currentUsername(http))));
    }

    @GetMapping("/lookup")
    public ResponseEntity<?> lookup(@PathVariable("projectKey") String projectKey,
                                    @RequestParam(name = "username", required = false) String username,
                                    HttpServletRequest http) {
        return handle(() -> memberService.findUserByExactUsername(projectKey, username, SessionUsers.currentUsername(http))
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "NOT_FOUND", "일치하는 사용자가 없습니다.")));
    }

    /** 신규 멤버 추가: 아이디 정확 일치만. 없는 아이디·SUPER_ADMIN·자기 자신은 동일한 404. */
    @PostMapping
    public ResponseEntity<?> add(@PathVariable("projectKey") String projectKey,
                                 @RequestBody AddMemberRequest request,
                                 HttpServletRequest http) {
        return handle(() -> ResponseEntity.ok(memberService.add(projectKey,
                request != null ? request.username() : null, request != null ? request.role() : null,
                SessionUsers.currentUsername(http))));
    }

    /** 기존 멤버 역할 변경: 이 프로젝트 멤버가 아닌 userId 는 404. */
    @PutMapping("/{userId}")
    public ResponseEntity<?> changeRole(@PathVariable("projectKey") String projectKey,
                                        @PathVariable("userId") Long userId,
                                        @RequestBody ChangeRoleRequest request,
                                        HttpServletRequest http) {
        return handle(() -> ResponseEntity.ok(memberService.changeRole(projectKey, userId,
                request != null ? request.role() : null, SessionUsers.currentUsername(http))));
    }

    @DeleteMapping("/{userId}")
    public ResponseEntity<?> revoke(@PathVariable("projectKey") String projectKey,
                                    @PathVariable("userId") Long userId,
                                    HttpServletRequest http) {
        return handle(() -> {
            memberService.revoke(projectKey, userId, SessionUsers.currentUsername(http));
            return ResponseEntity.ok(Map.of("success", true));
        });
    }

    private static ResponseEntity<?> handle(Supplier<ResponseEntity<?>> action) {
        try {
            return action.get();
        } catch (SecurityException e) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", e.getMessage());
        } catch (NoSuchElementException e) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", e.getMessage());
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
