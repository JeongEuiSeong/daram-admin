package com.daram.admin.management.controller;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.dto.SdkClientDto.AdminListResponse;
import com.daram.admin.management.dto.SdkClientDto.ClientInfo;
import com.daram.admin.management.dto.SdkClientDto.CreateRequest;
import com.daram.admin.management.dto.SdkClientDto.IssuedKeyResponse;
import com.daram.admin.management.dto.SdkClientDto.KeyInfo;
import com.daram.admin.management.dto.SdkClientDto.KeylessInfo;
import com.daram.admin.management.dto.SdkClientDto.RotateRequest;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.sdkauth.IssuedKey;
import com.daram.admin.management.sdkauth.SdkClientEntity;
import com.daram.admin.management.sdkauth.SdkClientKeyEntity;
import com.daram.admin.management.sdkauth.SdkClientKeyRepository;
import com.daram.admin.management.sdkauth.SdkClientRepository;
import com.daram.admin.management.sdkauth.SdkKeyService;
import com.daram.admin.management.sdkauth.SdkKeylessRequestRepository;
import com.daram.admin.management.sdkauth.SdkProjectArchivedException;
import com.daram.admin.management.security.SessionUsers;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * SDK 클라이언트 키 관리 API (SUPER_ADMIN 전용). 인터셉터가 /api/v1/admin/** 를 제한하지만 방어 심층화로 역할을 재확인한다.
 * 키 원문은 발급/교체 응답에만 담기며 GET 에는 접두부만 노출된다.
 */
@RestController
@RequestMapping("/api/v1/admin/projects/{projectKey}/sdk-clients")
@RequiredArgsConstructor
public class SdkClientAdminController {

    static final int DEFAULT_GRACE_HOURS = 24;
    static final Duration KEYLESS_WINDOW = Duration.ofHours(24);

    private final SdkKeyService keyService;
    private final SdkClientRepository clientRepository;
    private final SdkClientKeyRepository keyRepository;
    private final SdkKeylessRequestRepository keylessRepository;
    private final ProjectRepository projectRepository;
    private final Clock clock;

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<?> list(@PathVariable("projectKey") String projectKey, HttpServletRequest http) {
        return guarded(http, projectKey, () -> {
            List<SdkClientEntity> clients = clientRepository.findByProjectKey(projectKey).stream()
                    .sorted(Comparator.comparing(SdkClientEntity::getId)).toList();
            Map<Long, List<SdkClientKeyEntity>> keysByClient = clients.isEmpty() ? Map.of()
                    : keyRepository.findByClientIdIn(clients.stream().map(SdkClientEntity::getId).toList()).stream()
                            .sorted(Comparator.comparing(SdkClientKeyEntity::getId))
                            .collect(Collectors.groupingBy(SdkClientKeyEntity::getClientId));
            List<ClientInfo> infos = clients.stream().map(c -> new ClientInfo(
                    c.getId(), c.getEnvType(), c.getClientName(), c.getStatus().name(),
                    keysByClient.getOrDefault(c.getId(), List.of()).stream()
                            .map(k -> new KeyInfo(k.getKeyPrefix(), k.getStatus().name(), k.getExpiresAt(), k.getLastUsedAt()))
                            .toList(),
                    c.getLastUsedAt(), c.getCreatedAt())).toList();
            Instant since = Instant.now(clock).minus(KEYLESS_WINDOW);
            List<KeylessInfo> keyless = keylessRepository
                    .findByProjectKeyAndLastSeenAtAfterOrderByLastSeenAtDesc(projectKey, since).stream()
                    .map(r -> new KeylessInfo(r.getEnvType(), r.getInstanceId(), r.getPathGroup(),
                            r.getLastSeenAt(), r.getHitCount())).toList();
            return ResponseEntity.ok(new AdminListResponse(infos, keyless));
        });
    }

    @PostMapping
    public ResponseEntity<?> create(@PathVariable("projectKey") String projectKey,
                                    @RequestBody CreateRequest request, HttpServletRequest http) {
        return guarded(http, projectKey, () -> {
            if (request == null || request.envType() == null) {
                return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "envType 은 필수입니다.");
            }
            try {
                IssuedKey issued = keyService.createClient(projectKey, request.envType(), request.clientName(),
                        SessionUsers.currentUsername(http));
                return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(issued));
            } catch (IllegalStateException | DataIntegrityViolationException e) {
                // 중복 이름(사전 검사) 또는 동시 생성/접두부 충돌(유니크 제약). 메시지에 키 정보를 싣지 않는다.
                return error(HttpStatus.CONFLICT, "SDK_CLIENT_DUPLICATE", "같은 환경에 동일한 이름의 SDK 클라이언트가 이미 있습니다.");
            }
        });
    }

    @PostMapping("/{clientId}/rotate")
    public ResponseEntity<?> rotate(@PathVariable("projectKey") String projectKey, @PathVariable("clientId") Long clientId,
                                    @RequestBody(required = false) RotateRequest request, HttpServletRequest http) {
        return guarded(http, projectKey, () -> {
            if (!owns(projectKey, clientId)) {
                return clientNotFound();
            }
            int grace = request != null && request.graceHours() != null ? request.graceHours() : DEFAULT_GRACE_HOURS;
            try {
                IssuedKey issued = keyService.rotate(clientId, grace, SessionUsers.currentUsername(http));
                return ResponseEntity.ok(toResponse(issued));
            } catch (IllegalStateException e) {
                return error(HttpStatus.CONFLICT, "SDK_CLIENT_REVOKED", "폐기된 SDK 클라이언트는 키를 교체할 수 없습니다.");
            }
        });
    }

    @PostMapping("/{clientId}/revoke")
    public ResponseEntity<?> revoke(@PathVariable("projectKey") String projectKey, @PathVariable("clientId") Long clientId,
                                    HttpServletRequest http) {
        return guarded(http, projectKey, () -> {
            if (!owns(projectKey, clientId)) {
                return clientNotFound();
            }
            keyService.revoke(clientId, SessionUsers.currentUsername(http));
            return ResponseEntity.ok(Map.of("success", true));
        });
    }

    private boolean owns(String projectKey, Long clientId) {
        return clientRepository.findById(clientId).filter(c -> c.getProjectKey().equals(projectKey)).isPresent();
    }

    private static IssuedKeyResponse toResponse(IssuedKey k) {
        return new IssuedKeyResponse(k.clientId(), k.clientName(), k.keyPrefix(), k.rawKey());
    }

    private static ResponseEntity<?> clientNotFound() {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "SDK 클라이언트를 찾을 수 없습니다.");
    }

    /** SUPER_ADMIN 재확인 + 프로젝트 존재 확인(404) + 공통 예외 매핑(archived 409, 형식/범위 400). */
    private ResponseEntity<?> guarded(HttpServletRequest http, String projectKey, Supplier<ResponseEntity<?>> action) {
        try {
            if (SessionUsers.current(http).getRole() != RoleType.SUPER_ADMIN) {
                return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "최고관리자 전용 API 입니다.");
            }
        } catch (IllegalStateException | NullPointerException e) {
            return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "로그인이 필요하거나 세션(15분 유휴)이 만료되었습니다.");
        }
        if (!projectRepository.existsByProjectKey(projectKey)) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "프로젝트를 찾을 수 없습니다: " + projectKey);
        }
        try {
            return action.get();
        } catch (SdkProjectArchivedException e) {
            return error(HttpStatus.CONFLICT, "PROJECT_ARCHIVED", "보관된 프로젝트는 변경할 수 없습니다. 먼저 프로젝트를 복구하세요.");
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", e.getMessage());
        }
    }

    private static ResponseEntity<?> error(HttpStatus status, String error, String message) {
        return ResponseEntity.status(status).body(Map.of("status", status.value(), "error", error, "message", message));
    }
}
