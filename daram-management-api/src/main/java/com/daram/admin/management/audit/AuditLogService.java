package com.daram.admin.management.audit;

import com.daram.admin.management.domain.AuditLogEntity;
import com.daram.admin.management.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;

    @Transactional
    public void log(String action, String targetType, String targetId, String operator, String detailJson) {
        logWithContext(action, targetType, targetId, operator, detailJson, null, null, null, null, null, null, null, null);
    }

    /**
     * 호출 트랜잭션과 독립된 새 트랜잭션으로 기록한다. 호출자가 예외로 롤백되어도 감사 행은 남아야 하는
     * 거부/실패 이벤트(예: DELETE_PROJECT_REJECTED)용.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logIsolated(String action, String targetType, String targetId, String operator, String detailJson) {
        logWithContext(action, targetType, targetId, operator, detailJson, null, null, null, null, null, null, null, null);
    }

    @Transactional
    public void logWithContext(
            String action, String targetType, String targetId, String operator, String detailJson,
            String clientIp, String userAgent, String traceId, String httpMethod, String endpoint,
            Integer statusCode, String beforeDiff, String afterDiff) {

        AuditLogEntity entity = AuditLogEntity.builder()
                .action(action)
                .targetType(targetType)
                .targetId(targetId)
                .operator(operator != null ? operator : "SYSTEM")
                .detailJson(detailJson)
                .clientIp(clientIp)
                .userAgent(userAgent)
                .traceId(traceId)
                .httpMethod(httpMethod)
                .endpoint(endpoint)
                .statusCode(statusCode)
                .beforeDiff(beforeDiff)
                .afterDiff(afterDiff)
                .createdAt(Instant.now())
                .build();

        auditLogRepository.save(entity);
    }
}
