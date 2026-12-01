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
