package com.daram.admin.common.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class HashUtil {

    private HashUtil() {}

    /**
     * 문자열의 SHA-256 해시를 16진수 문자열로 반환
     */
    public static String sha256(String input) {
        if (input == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hashBytes) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }

    /**
     * Feature Flag 결정론적(Deterministic) 사용자 버킷 계산 (0 ~ 99)
     * 동일한 flagKey와 userId에 대해서는 항상 일관된 정수 버킷(0-99)을 반환합니다.
     */
    public static int calculateUserBucket(String flagKey, String userId) {
        if (flagKey == null || userId == null) {
            return 0;
        }
        String combined = flagKey + ":" + userId;
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] hash = digest.digest(combined.getBytes(StandardCharsets.UTF_8));
            // 앞 4바이트를 양의 정수로 변환 후 100 모듈러
            int val = ((hash[0] & 0x7F) << 24)
                    | ((hash[1] & 0xFF) << 16)
                    | ((hash[2] & 0xFF) << 8)
                    | (hash[3] & 0xFF);
            return Math.abs(val % 100);
        } catch (NoSuchAlgorithmException e) {
            return Math.abs(combined.hashCode() % 100);
        }
    }
}
