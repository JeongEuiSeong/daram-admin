package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * SDK 엔드포인트의 project/env 범위 강제.
 * - principal(키 인증)이 있으면: 요청 값이 null/공백이면 principal 값으로 채우고, 값이 다르면 {@link SdkScopeMismatchException}.
 * - principal 이 없으면(PERMISSIVE keyless): 요청 값을 그대로 쓰고 keyless 요청으로 집계한다.
 */
@Component
public class SdkScopeGuard {

    public static final String REASON_REQUEST_SCOPE = "REQUEST_SCOPE";
    public static final String REASON_LOCK_KEY = "LOCK_KEY";
    public static final String REASON_ROW_OWNER = "ROW_OWNER";

    static final int MAX_INSTANCE_ID = 128;
    static final int MAX_PROJECT_KEY = 64;

    /** 요청이 사용할 범위. clientName 이 null 이면 키 없는(PERMISSIVE) 요청이다. */
    public record Scope(String projectKey, EnvironmentType envType, String clientName) {

        public boolean authenticated() {
            return clientName != null;
        }

        /** 기존 행 소유 검사: 키 인증 요청이 다른 project/env 소유 행을 건드리면 403. keyless 는 기존 동작을 유지한다. */
        public void assertOwns(String rowProjectKey, EnvironmentType rowEnvType) {
            if (authenticated() && (!projectKey.equals(rowProjectKey) || envType != rowEnvType)) {
                throw new SdkScopeMismatchException(REASON_ROW_OWNER);
            }
        }
    }

    private final SdkKeylessRecorder keylessRecorder;

    public SdkScopeGuard(SdkKeylessRecorder keylessRecorder) {
        this.keylessRecorder = keylessRecorder;
    }

    public Optional<SdkPrincipal> principal(HttpServletRequest req) {
        return SdkClientAuthFilter.principal(req);
    }

    public Scope resolve(HttpServletRequest req, String requestedProjectKey, EnvironmentType requestedEnv,
                         String instanceId, String pathGroup) {
        Optional<SdkPrincipal> principal = principal(req);
        if (principal.isEmpty()) {
            recordKeyless(requestedProjectKey, requestedEnv, instanceId, pathGroup);
            return new Scope(requestedProjectKey, requestedEnv, null);
        }
        return against(principal.get(), requestedProjectKey, requestedEnv);
    }

    /** keyless 집계 없이 범위만 검사/보정한다(텔레메트리 항목처럼 한 요청에 범위 값이 여러 개일 때). */
    public Scope check(HttpServletRequest req, String requestedProjectKey, EnvironmentType requestedEnv) {
        return principal(req)
                .map(p -> against(p, requestedProjectKey, requestedEnv))
                .orElseGet(() -> new Scope(requestedProjectKey, requestedEnv, null));
    }

    /**
     * lockKey 는 SDK·서버 모두 projectKey:envType:jobKey 형식이다. 다시 감싸지 않고 접두부만 principal 과 대조한다.
     * principal 이 없으면(keyless) 검사하지 않는다.
     */
    public void assertLockKey(HttpServletRequest req, String lockKey) {
        Optional<SdkPrincipal> principal = principal(req);
        if (principal.isEmpty()) {
            return;
        }
        String prefix = principal.get().projectKey() + ":" + principal.get().envType().name() + ":";
        if (lockKey == null || !lockKey.startsWith(prefix) || lockKey.length() == prefix.length()) {
            throw new SdkScopeMismatchException(REASON_LOCK_KEY);
        }
    }

    /** 클라이언트가 보낸 값으로 집계하므로 컬럼 크기를 넘는 instanceId 는 잘라내고, 너무 긴 projectKey 는 건너뛴다. */
    public void recordKeyless(String projectKey, EnvironmentType envType, String instanceId, String pathGroup) {
        if (projectKey == null || projectKey.length() > MAX_PROJECT_KEY) {
            return;
        }
        String instance = instanceId != null && instanceId.length() > MAX_INSTANCE_ID
                ? instanceId.substring(0, MAX_INSTANCE_ID) : instanceId;
        keylessRecorder.record(projectKey, envType, instance, pathGroup);
    }

    private static Scope against(SdkPrincipal p, String requestedProjectKey, EnvironmentType requestedEnv) {
        String projectKey = requestedProjectKey == null || requestedProjectKey.isBlank()
                ? p.projectKey() : requestedProjectKey;
        EnvironmentType envType = requestedEnv == null ? p.envType() : requestedEnv;
        if (!p.projectKey().equals(projectKey) || p.envType() != envType) {
            throw new SdkScopeMismatchException(REASON_REQUEST_SCOPE);
        }
        return new Scope(p.projectKey(), p.envType(), p.clientName());
    }
}
