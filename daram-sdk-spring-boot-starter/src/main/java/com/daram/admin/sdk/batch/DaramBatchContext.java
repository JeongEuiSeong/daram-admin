package com.daram.admin.sdk.batch;

import com.daram.admin.common.enums.BatchTriggerType;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 배치 실행 중 파라미터 조회, 처리 건수 기록, 우아한 중단(Graceful Stop) 제어를 위한 컨텍스트
 */
@Getter
public class DaramBatchContext {

    private final String executionId;
    private final String jobKey;
    private final BatchTriggerType triggerType;
    private final String triggeredBy;
    private final Map<String, Object> params;

    private final AtomicLong processedCount = new AtomicLong(0);
    private final AtomicLong successCount = new AtomicLong(0);
    private final AtomicLong failCount = new AtomicLong(0);
    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    /** 업무 지표 (예: 수신/저장 건수). 성공/실패 카운트와 별개로 실행 이력에 함께 보고됨 */
    private final Map<String, java.util.concurrent.atomic.AtomicLong> metrics =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>());

    public DaramBatchContext(String executionId, String jobKey, BatchTriggerType triggerType,
                             String triggeredBy, String paramsJson, ObjectMapper objectMapper) {
        this.executionId = executionId;
        this.jobKey = jobKey;
        this.triggerType = triggerType;
        this.triggeredBy = triggeredBy;
        this.params = parseParams(paramsJson, objectMapper);
    }

    private Map<String, Object> parseParams(String json, ObjectMapper objectMapper) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    public String getParam(String key, String defaultValue) {
        Object val = params.get(key);
        return val != null ? String.valueOf(val) : defaultValue;
    }

    public int getIntParam(String key, int defaultValue) {
        Object val = params.get(key);
        if (val == null) return defaultValue;
        if (val instanceof Number num) return num.intValue();
        try {
            return Integer.parseInt(String.valueOf(val));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public boolean getBooleanParam(String key, boolean defaultValue) {
        Object val = params.get(key);
        if (val == null) return defaultValue;
        if (val instanceof Boolean b) return b;
        return Boolean.parseBoolean(String.valueOf(val));
    }

    public void incrementSuccess() {
        processedCount.incrementAndGet();
        successCount.incrementAndGet();
    }

    public void incrementFail() {
        processedCount.incrementAndGet();
        failCount.incrementAndGet();
    }

    public void addCounts(long success, long fail) {
        processedCount.addAndGet(success + fail);
        successCount.addAndGet(success);
        failCount.addAndGet(fail);
    }

    /**
     * 업무 지표를 누적한다. 같은 이름으로 여러 번 호출하면 합산되며, 처음 기록한 순서대로 표시된다.
     * 예: ctx.addMetric("수신 건수", fetched);
     */
    public void addMetric(String name, long delta) {
        if (name == null || name.isBlank()) {
            return;
        }
        metrics.computeIfAbsent(name, k -> new AtomicLong(0)).addAndGet(delta);
    }

    /** 업무 지표를 지정한 값으로 덮어쓴다. */
    public void setMetric(String name, long value) {
        if (name == null || name.isBlank()) {
            return;
        }
        metrics.computeIfAbsent(name, k -> new AtomicLong(0)).set(value);
    }

    /** 현재까지 기록된 업무 지표의 순서 보존 스냅샷 (보고용) */
    public Map<String, Long> getMetrics() {
        synchronized (metrics) {
            Map<String, Long> copy = new java.util.LinkedHashMap<>();
            metrics.forEach((k, v) -> copy.put(k, v.get()));
            return copy;
        }
    }

    public void requestStop() {
        stopRequested.set(true);
    }

    public boolean isStopRequested() {
        return stopRequested.get();
    }

    public void markStopped() {
        stopped.set(true);
    }

    public boolean isStopped() {
        return stopped.get();
    }
}
