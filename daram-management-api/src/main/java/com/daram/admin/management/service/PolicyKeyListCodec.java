package com.daram.admin.management.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.TreeSet;

/**
 * SDK가 보고한 정책 키 이름 목록을 컬럼 저장용 JSON 배열 문자열로 정제/직렬화한다.
 * null = 보고 없음(unknown), [] = 보고했으나 비어 있음. 키 이름만 다루며 정책 값은 절대 다루지 않는다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PolicyKeyListCodec {

    public static final int MAX_KEYS = 500;
    public static final int MAX_KEY_LENGTH = 128;

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};

    private final ObjectMapper objectMapper;

    public String encode(List<String> keys, String instanceId) {
        if (keys == null) {
            return null;
        }
        int tooLong = 0;
        TreeSet<String> sanitized = new TreeSet<>();
        for (String raw : keys) {
            if (raw == null) {
                continue;
            }
            String key = raw.trim();
            if (key.isEmpty()) {
                continue;
            }
            if (key.length() > MAX_KEY_LENGTH) {
                // 잘라 붙이면 다른 정책 키처럼 보이므로 버린다.
                tooLong++;
                continue;
            }
            sanitized.add(key);
        }
        List<String> result = List.copyOf(sanitized);
        int overflow = Math.max(0, result.size() - MAX_KEYS);
        if (overflow > 0) {
            result = result.subList(0, MAX_KEYS);
        }
        if (tooLong > 0 || overflow > 0) {
            log.warn("Policy key report trimmed: instanceId={}, droppedOverlong={}, droppedOverflow={}",
                    instanceId, tooLong, overflow);
        }
        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            log.warn("Policy key report could not be encoded: instanceId={}", instanceId);
            return null;
        }
    }

    public List<String> decode(String json) {
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, STRING_LIST);
        } catch (Exception e) {
            log.warn("Stored policy key list is not valid JSON; treating as unknown");
            return null;
        }
    }
}
