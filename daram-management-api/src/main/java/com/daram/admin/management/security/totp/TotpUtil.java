package com.daram.admin.management.security.totp;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.SecureRandom;

/**
 * RFC 6238 표준 Time-based One-Time Password (TOTP) 유틸리티 (Google Authenticator 호환)
 * - 외부 라이브러리 없이 순수 Java 암호화(HmacSHA1)로 견고하게 동작
 * - 시간 오차 보정(Window: +-1 스텝, 즉 30초 전후 허용)
 */
public final class TotpUtil {

    private static final String HMAC_ALGO = "HmacSHA1";
    private static final int TIME_STEP_SECONDS = 30;
    private static final int DIGITS = 6;
    private static final int MODULO = 1_000_000;
    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private TotpUtil() {}

    /**
     * 신규 사용자용 Base32 16바이트 Secret Key 생성
     */
    public static String generateSecretKey() {
        SecureRandom random = new SecureRandom();
        byte[] bytes = new byte[20];
        random.nextBytes(bytes);
        return encodeBase32(bytes);
    }

    /**
     * Google Authenticator 등록용 otpauth URL 생성
     */
    public static String getOtpAuthUrl(String issuer, String accountName, String secretKey) {
        return String.format("otpauth://totp/%s:%s?secret=%s&issuer=%s&algorithm=SHA1&digits=6&period=30",
                issuer, accountName, secretKey, issuer);
    }

    /**
     * 사용자가 입력한 6자리 OTP 검증 (현재 시간 기준 +-1 창 검사)
     */
    public static boolean verifyCode(String secretKey, String codeStr) {
        if (secretKey == null || codeStr == null || codeStr.length() != DIGITS) {
            return false;
        }

        try {
            int code = Integer.parseInt(codeStr);
            long currentTimeSeconds = System.currentTimeMillis() / 1000L;
            long currentStep = currentTimeSeconds / TIME_STEP_SECONDS;

            // 시간 오차 허용: 이전 30초, 현재 30초, 다음 30초
            for (int i = -1; i <= 1; i++) {
                if (generateCodeForStep(secretKey, currentStep + i) == code) {
                    return true;
                }
            }
        } catch (NumberFormatException ignored) {
            return false;
        }
        return false;
    }

    public static int generateCurrentCode(String secretKey) {
        long currentStep = (System.currentTimeMillis() / 1000L) / TIME_STEP_SECONDS;
        return generateCodeForStep(secretKey, currentStep);
    }

    private static int generateCodeForStep(String secretKey, long step) {
        try {
            byte[] keyBytes = decodeBase32(secretKey);
            byte[] data = ByteBuffer.allocate(8).putLong(step).array();

            Mac mac = Mac.getInstance(HMAC_ALGO);
            mac.init(new SecretKeySpec(keyBytes, HMAC_ALGO));
            byte[] hash = mac.doFinal(data);

            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);

            return binary % MODULO;
        } catch (Exception e) {
            throw new RuntimeException("TOTP code generation failed", e);
        }
    }

    // --- Base32 Encode / Decode ---
    public static String encodeBase32(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int buffer = 0;
        int next = 0;
        int bitsLeft = 0;
        while (next < data.length || bitsLeft > 0) {
            if (bitsLeft < 5) {
                if (next < data.length) {
                    buffer <<= 8;
                    buffer |= (data[next++] & 0xFF);
                    bitsLeft += 8;
                } else {
                    int pad = 5 - bitsLeft;
                    buffer <<= pad;
                    bitsLeft += pad;
                }
            }
            int index = (buffer >> (bitsLeft - 5)) & 0x1F;
            bitsLeft -= 5;
            sb.append(BASE32_ALPHABET.charAt(index));
        }
        return sb.toString();
    }

    public static byte[] decodeBase32(String base32) {
        String clean = base32.toUpperCase().replaceAll("[^A-Z2-7]", "");
        byte[] bytes = new byte[clean.length() * 5 / 8];
        int buffer = 0;
        int bitsLeft = 0;
        int count = 0;
        for (char c : clean.toCharArray()) {
            int val = BASE32_ALPHABET.indexOf(c);
            if (val < 0) continue;
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                bytes[count++] = (byte) ((buffer >> (bitsLeft - 8)) & 0xFF);
                bitsLeft -= 8;
            }
        }
        return bytes;
    }
}
