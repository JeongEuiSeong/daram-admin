package com.daram.admin.common.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 개인정보 및 민감 데이터 마스킹 유틸리티
 * - 1단계: JSON 필드명(Field-Name) 기반 마스킹 (password, cvv, secret, token, pin 등)
 * - 2단계: 정규식 포맷 패턴(Format-Pattern) 기반 마스킹 (주민번호, 카드번호, 휴대폰, 이메일, 토큰 등)
 */
public final class MaskingUtil {

    private MaskingUtil() {}

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    // 1. 민감 JSON 필드명 키워드 목록 (소문자, 특수문자 제거 기준)
    private static final Set<String> SENSITIVE_FIELD_NAMES = Set.of(
            "password", "pwd", "passwd",
            "cvv", "cvc", "securitycode", "security_code",
            "secret", "secretkey", "secret_key", "apikey", "api_key",
            "token", "accesstoken", "access_token", "refreshtoken", "refresh_token",
            "pin", "pincode", "pin_code",
            "accountnumber", "accountno", "account_no", "account_number",
            "jumin", "rrn", "ssn"
    );

    // 비정형 텍스트 및 JSON 정규식 Fallback 패턴
    private static final Pattern SENSITIVE_KEY_VALUE_PATTERN = Pattern.compile(
            "(?i)\"([^\"]*?(?:password|pwd|cvv|cvc|secret|apikey|token|pin|account_?no|account_?number)[^\"]*?)\"\\s*:\\s*(\"[^\"]*\"|\\d+|true|false|null)"
    );

    // 2. 포맷 패턴 정의
    // 주민등록번호 패턴 (6자리-7자리)
    private static final Pattern RRN_PATTERN = Pattern.compile("(\\d{6})[- ]?([1-4]\\d{6})");

    // 신용카드 번호 패턴 (16자리)
    private static final Pattern CARD_PATTERN = Pattern.compile("(\\d{4})[- ]?(\\d{4})[- ]?(\\d{4})[- ]?(\\d{4})");

    // 휴대폰 번호 패턴 (010-XXXX-XXXX)
    private static final Pattern PHONE_PATTERN = Pattern.compile("(01[016789])[- ]?(\\d{3,4})[- ]?(\\d{4})");

    // 이메일 패턴
    private static final Pattern EMAIL_PATTERN = Pattern.compile("([a-zA-Z0-9_.+-]+)@([a-zA-Z0-9-]+\\.[a-zA-Z0-9-.]+)");

    // Authorization Header 패턴 (Bearer / Basic)
    private static final Pattern AUTH_HEADER_PATTERN = Pattern.compile("(?i)(bearer|basic)\\s+([a-zA-Z0-9._~+/-]+=*)");

    /**
     * 필드명 검사와 포맷 패턴 검사를 모두 적용한 종합 마스킹
     */
    public static String maskAll(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }

        // 1단계: JSON 필드명(Field-Name) 기반 마스킹 (password, cvv, token 등)
        String masked = maskFields(input);

        // 2단계: 정규식 포맷 패턴(Format-Pattern) 기반 마스킹 (카드, 주민, 휴대폰, 이메일, 토큰)
        masked = maskRrn(masked);
        masked = maskCard(masked);
        masked = maskPhone(masked);
        masked = maskEmail(masked);
        masked = maskAuthHeader(masked);

        return masked;
    }

    /**
     * 1단계: 필드명 기반 마스킹
     * JSON 파싱이 가능하면 JsonNode 트리를 재귀 순회하여 값을 '********'로 마스킹하고,
     * 파싱 실패 시 정규식 기반으로 치환합니다.
     */
    public static String maskFields(String input) {
        if (input == null || input.isBlank()) {
            return input;
        }

        try {
            // JSON 트리 파싱 시도
            JsonNode rootNode = OBJECT_MAPPER.readTree(input);
            if (rootNode != null && (rootNode.isObject() || rootNode.isArray())) {
                maskJsonNode(rootNode);
                return OBJECT_MAPPER.writeValueAsString(rootNode);
            }
        } catch (Exception ignored) {
            // JSON 형식이 아닌 경우 Fallback으로 정규식 처리
        }

        // 비정형 텍스트 또는 JSON Fallback 정규식 치환
        return SENSITIVE_KEY_VALUE_PATTERN.matcher(input).replaceAll("\"$1\": \"********\"");
    }

    private static void maskJsonNode(JsonNode node) {
        if (node.isObject()) {
            ObjectNode objectNode = (ObjectNode) node;
            Iterator<Map.Entry<String, JsonNode>> fields = objectNode.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                String fieldName = field.getKey();
                JsonNode valueNode = field.getValue();

                if (isSensitiveField(fieldName)) {
                    // 민감 필드 감지 시 값 마스킹
                    objectNode.set(fieldName, new TextNode("********"));
                } else if (valueNode.isContainerNode()) {
                    // 중첩 객체/배열 재귀 탐색
                    maskJsonNode(valueNode);
                }
            }
        } else if (node.isArray()) {
            ArrayNode arrayNode = (ArrayNode) node;
            for (JsonNode item : arrayNode) {
                if (item.isContainerNode()) {
                    maskJsonNode(item);
                }
            }
        }
    }

    private static boolean isSensitiveField(String fieldName) {
        if (fieldName == null) return false;
        // camelCase, snake_case, kebab-case 정규화 (특수문자 제거 후 소문자 비교)
        String normalized = fieldName.toLowerCase().replaceAll("[_\\-]", "");
        for (String keyword : SENSITIVE_FIELD_NAMES) {
            if (normalized.contains(keyword.replaceAll("[_\\-]", ""))) {
                return true;
            }
        }
        return false;
    }

    // 2단계 포맷 패턴별 마스킹 메서드들

    public static String maskRrn(String input) {
        if (input == null) return null;
        return RRN_PATTERN.matcher(input).replaceAll("$1-*******");
    }

    public static String maskCard(String input) {
        if (input == null) return null;
        return CARD_PATTERN.matcher(input).replaceAll("$1-****-****-$4");
    }

    public static String maskPhone(String input) {
        if (input == null) return null;
        return PHONE_PATTERN.matcher(input).replaceAll("$1-****-$3");
    }

    public static String maskEmail(String input) {
        if (input == null) return null;
        return EMAIL_PATTERN.matcher(input).replaceAll(m -> {
            String name = m.group(1);
            String domain = m.group(2);
            if (name.length() <= 2) {
                return name.charAt(0) + "*@" + domain;
            }
            return name.substring(0, 2) + "****@" + domain;
        });
    }

    public static String maskAuthHeader(String input) {
        if (input == null) return null;
        return AUTH_HEADER_PATTERN.matcher(input).replaceAll("$1 [MASKED_TOKEN]");
    }
}
