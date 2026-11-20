package com.daram.admin.sdk.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import com.fasterxml.jackson.databind.JavaType;

@Aspect
@RequiredArgsConstructor
@Slf4j
public class IdempotentAspect {

    private final IdempotencyStore idempotencyStore;
    private final ObjectMapper objectMapper;
    private final ExpressionParser parser = new SpelExpressionParser();
    private final ParameterNameDiscoverer paramDiscoverer = new DefaultParameterNameDiscoverer();

    @Around("@annotation(idempotent)")
    public Object handleIdempotency(ProceedingJoinPoint joinPoint, Idempotent idempotent) throws Throwable {
        String key = resolveKey(joinPoint, idempotent);

        if (key == null || key.isBlank()) {
            log.warn("[Idempotency] 멱등키가 지정되지 않아 멱등 가드를 건너뛰고 비즈니스 로직을 실행합니다.");
            return joinPoint.proceed();
        }

        // 1. 락 선점 시도
        boolean acquired = idempotencyStore.tryAcquire(key, idempotent.ttlSeconds());

        if (!acquired) {
            IdempotencyRecord existing = idempotencyStore.get(key);

            if (existing != null && existing.getStatus() == IdempotencyStatus.IN_PROGRESS) {
                // 선행 요청이 아직 실행 중인 상태에서 동일 키 재인입 (동시성 경합 차단)
                log.warn("[Idempotency Conflict] 멱등키 '{}'가 현재 처리 중입니다. 동시 요청을 409 차단합니다.", key);
                throw new IdempotencyConflictException(key, idempotent.messageOnConflict());
            }

            if (existing != null && existing.getStatus() == IdempotencyStatus.COMPLETED) {
                // 이미 성공적으로 완료된 요청 -> 비즈니스 로직을 실행하지 않고 이전 결과 즉시 반환!
                log.info("[Idempotency Cache Hit] 멱등키 '{}'의 이전 처리 결과를 캐시에서 복원하여 반환합니다.", key);
                return restoreResponse(joinPoint, existing);
            }
        }

        // 2. 최초 요청 실행
        try {
            Object result = joinPoint.proceed();
            // 3. 성공 시 응답 캐싱 및 COMPLETED 전이
            idempotencyStore.saveResponse(key, result, idempotent.ttlSeconds());
            return result;
        } catch (Throwable ex) {
            // 4. 예외 발생 시 설정에 따라 멱등키 해제 (재시도 허용)
            if (idempotent.releaseOnFailure()) {
                log.warn("[Idempotency Released] 멱등키 '{}' 비즈니스 처리 중 예외 발생으로 락을 해제합니다: {}", key, ex.getMessage());
                idempotencyStore.release(key);
            }
            throw ex;
        }
    }

    private String resolveKey(ProceedingJoinPoint joinPoint, Idempotent idempotent) {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Method method = signature.getMethod();
        Object[] args = joinPoint.getArgs();

        // 1. SpEL 표현식 평가
        if (!idempotent.key().isBlank()) {
            StandardEvaluationContext context = new StandardEvaluationContext();
            String[] paramNames = paramDiscoverer.getParameterNames(method);
            if (paramNames != null) {
                for (int i = 0; i < paramNames.length; i++) {
                    context.setVariable(paramNames[i], args[i]);
                }
            }
            try {
                Object value = parser.parseExpression(idempotent.key()).getValue(context);
                if (value != null) {
                    return value.toString();
                }
            } catch (Exception e) {
                log.warn("Failed to evaluate SpEL key expression: {}", idempotent.key(), e);
            }
        }

        // 2. HTTP 요청 헤더에서 추출
        if (!idempotent.headerName().isBlank()) {
            ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attributes != null) {
                HttpServletRequest request = attributes.getRequest();
                String headerVal = request.getHeader(idempotent.headerName());
                if (headerVal != null && !headerVal.isBlank()) {
                    return headerVal;
                }
            }
        }

        return null;
    }

    private Object restoreResponse(ProceedingJoinPoint joinPoint, IdempotencyRecord record) {
        if (record.getCachedResponseJson() == null) {
            return null;
        }

        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Class<?> returnType = signature.getReturnType();

        try {
            CachedResponsePayload payload = objectMapper.readValue(record.getCachedResponseJson(), CachedResponsePayload.class);
            if (payload.isResponseEntity() || ResponseEntity.class.isAssignableFrom(returnType)) {
                Object body = null;
                if (payload.getBodyJson() != null) {
                    Type genericReturnType = signature.getMethod().getGenericReturnType();
                    if (genericReturnType instanceof ParameterizedType pt && pt.getActualTypeArguments().length > 0) {
                        Type typeArg = pt.getActualTypeArguments()[0];
                        if (typeArg.equals(Object.class) || typeArg.getTypeName().startsWith("?")) {
                            body = objectMapper.readValue(payload.getBodyJson(), Object.class);
                        } else {
                            JavaType javaType = objectMapper.getTypeFactory().constructType(typeArg);
                            body = objectMapper.readValue(payload.getBodyJson(), javaType);
                        }
                    } else {
                        body = objectMapper.readValue(payload.getBodyJson(), Object.class);
                    }
                }
                return ResponseEntity.status(payload.getStatusCode()).body(body);
            } else {
                if (payload.getBodyJson() == null) {
                    return null;
                }
                return objectMapper.readValue(payload.getBodyJson(), returnType);
            }
        } catch (Exception e) {
            try {
                // 이전 단일 JSON 포맷 하위 호환
                return objectMapper.readValue(record.getCachedResponseJson(), returnType);
            } catch (Exception ex) {
                log.error("Failed to deserialize cached idempotency response for key: {}", record.getKey(), e);
                return null;
            }
        }
    }
}
