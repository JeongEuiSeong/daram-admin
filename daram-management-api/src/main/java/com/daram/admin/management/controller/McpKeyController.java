package com.daram.admin.management.controller;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.mcpkey.McpKeyService;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.security.SessionUsers;
import com.daram.admin.management.security.project.ProjectAgnostic;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.Map;
import java.util.Set;

/**
 * 세션 인증용 MCP 키 관리 API. 본인 키는 발급·목록·폐기, 다른 사용자의 키는 최고 관리자만 목록·폐기한다.
 * 비관리자는 인터셉터의 전역 허용 목록이 막지만 방어 심층화로 역할을 재확인한다.
 * 원문 키는 발급 응답에만 담기며 로그·감사·예외 메시지에 남기지 않는다.
 */
@RestController
@ProjectAgnostic
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class McpKeyController {

    private final McpKeyService keyService;
    private final UserRepository userRepository;

    /** expiryDays 를 생략하면 서버 기본값(30일)을 쓴다. */
    public record IssueRequest(String name, Set<String> projectKeys, Integer expiryDays) {
    }

    @GetMapping("/me/mcp-keys")
    public ResponseEntity<?> listMine(HttpServletRequest http) {
        return ResponseEntity.ok(keyService.list(SessionUsers.current(http).getUserId()));
    }

    @PostMapping("/me/mcp-keys")
    public ResponseEntity<?> issueMine(@RequestBody IssueRequest request, HttpServletRequest http) {
        AuthDto.LoginSuccessResponse me = SessionUsers.current(http);
        try {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .cacheControl(CacheControl.noStore())
                    .body(keyService.issue(me.getUserId(), request.name(), request.projectKeys(),
                            request.expiryDays(), me.getUsername()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", e.getMessage());
        }
    }

    @PostMapping("/me/mcp-keys/{keyId}/revoke")
    public ResponseEntity<?> revokeMine(@PathVariable("keyId") Long keyId, HttpServletRequest http) {
        AuthDto.LoginSuccessResponse me = SessionUsers.current(http);
        return revoke(me.getUserId(), keyId, me.getUsername());
    }

    @GetMapping("/users/{userId}/mcp-keys")
    public ResponseEntity<?> listOfUser(@PathVariable("userId") Long userId, HttpServletRequest http) {
        if (!isSuperAdmin(http)) {
            return forbidden();
        }
        if (!userRepository.existsById(userId)) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "사용자를 찾을 수 없습니다.");
        }
        return ResponseEntity.ok(keyService.list(userId));
    }

    @PostMapping("/users/{userId}/mcp-keys/{keyId}/revoke")
    public ResponseEntity<?> revokeOfUser(@PathVariable("userId") Long userId, @PathVariable("keyId") Long keyId,
                                          HttpServletRequest http) {
        if (!isSuperAdmin(http)) {
            return forbidden();
        }
        return revoke(userId, keyId, SessionUsers.currentUsername(http));
    }

    /** 남의 키와 없는 키는 서비스가 구분하지 않으므로 같은 404 로 답한다(키 id 탐색 방지). */
    private ResponseEntity<?> revoke(Long userId, Long keyId, String actor) {
        try {
            keyService.revoke(userId, keyId, actor);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (IllegalArgumentException e) {
            return keyNotFound();
        }
    }

    /** 본문이 없거나 JSON 형식이 틀린 요청. 파서 메시지는 돌려주지 않는다. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<?> onUnreadableBody() {
        return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "요청 형식이 올바르지 않습니다. 이름, 프로젝트, 만료일을 확인하세요.");
    }

    /** 숫자가 아닌 id 는 없는 키와 같게 다룬다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> onInvalidId() {
        return keyNotFound();
    }

    private static boolean isSuperAdmin(HttpServletRequest http) {
        return SessionUsers.current(http).getRole() == RoleType.SUPER_ADMIN;
    }

    private static ResponseEntity<?> forbidden() {
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "최고관리자 전용 API 입니다.");
    }

    private static ResponseEntity<?> keyNotFound() {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "키를 찾을 수 없습니다.");
    }

    private static ResponseEntity<?> error(HttpStatus status, String error, String message) {
        return ResponseEntity.status(status).body(Map.of("status", status.value(), "error", error, "message", message));
    }
}
