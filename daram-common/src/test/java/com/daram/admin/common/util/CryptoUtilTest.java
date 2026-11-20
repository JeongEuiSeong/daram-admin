package com.daram.admin.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;

import static org.assertj.core.api.Assertions.assertThat;

class CryptoUtilTest {

    @Test
    @DisplayName("AES-GCM-256 암호화 및 복호화가 정상적으로 동작해야 한다")
    void encryptAndDecryptSuccess() {
        SecretKey key = CryptoUtil.generateKey();
        String plainText = "MySuperSecretApiKey_12345!@#$";

        String cipherText = CryptoUtil.encrypt(plainText, key);
        assertThat(cipherText).isNotEqualTo(plainText);

        String decrypted = CryptoUtil.decrypt(cipherText, key);
        assertThat(decrypted).isEqualTo(plainText);
    }

    @Test
    @DisplayName("SecretKey의 Base64 인코딩 및 복원이 정상 동작해야 한다")
    void keySerializationSuccess() {
        SecretKey key = CryptoUtil.generateKey();
        String base64 = CryptoUtil.keyToBase64(key);
        SecretKey restoredKey = CryptoUtil.keyFromBase64(base64);

        String plainText = "VerificationMessage";
        String cipherText = CryptoUtil.encrypt(plainText, key);
        String decrypted = CryptoUtil.decrypt(cipherText, restoredKey);

        assertThat(decrypted).isEqualTo(plainText);
    }
}
