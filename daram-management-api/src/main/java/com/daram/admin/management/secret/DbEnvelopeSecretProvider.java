package com.daram.admin.management.secret;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.enums.SecretProviderType;
import com.daram.admin.common.util.CryptoUtil;
import com.daram.admin.management.domain.SecretEntity;
import com.daram.admin.management.repository.SecretRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Optional;
import java.util.UUID;

@Component
public class DbEnvelopeSecretProvider implements SecretProvider {

    private final SecretRepository secretRepository;
    private final SecretKey masterKey;
    private final String masterKeyId = "master-key-v1";

    public DbEnvelopeSecretProvider(
            SecretRepository secretRepository,
            @Value("${daram.secret.master-key}") String masterKeyBase64) {
        this.secretRepository = secretRepository;
        this.masterKey = CryptoUtil.keyFromBase64(masterKeyBase64);
    }

    @Override
    public SecretProviderType getProviderType() {
        return SecretProviderType.DB_ENCRYPTED;
    }

    @Override
    public String storeSecret(String projectKey, EnvironmentType envType, String secretKey, String plainValue) {
        // 기존 동일 키가 있으면 업데이트, 없으면 신규 refId 생성
        Optional<SecretEntity> existing = secretRepository.findByProjectKeyAndEnvTypeAndSecretKey(projectKey, envType, secretKey);
        String encrypted = CryptoUtil.encrypt(plainValue, masterKey);

        if (existing.isPresent()) {
            SecretEntity entity = existing.get();
            entity.setEncryptedValue(encrypted);
            entity.setMasterKeyId(masterKeyId);
            secretRepository.save(entity);
            return entity.getRefId();
        } else {
            String refId = "sec-" + UUID.randomUUID().toString().substring(0, 12);
            SecretEntity entity = SecretEntity.builder()
                    .refId(refId)
                    .projectKey(projectKey)
                    .envType(envType)
                    .secretKey(secretKey)
                    .encryptedValue(encrypted)
                    .providerType(SecretProviderType.DB_ENCRYPTED)
                    .masterKeyId(masterKeyId)
                    .build();
            secretRepository.save(entity);
            return refId;
        }
    }

    @Override
    public String resolveSecret(String projectKey, EnvironmentType envType, String refId) {
        // project/env 범위 안에서만 찾는다. 범위 밖 refId 는 존재하지 않는 것과 구분하지 않는다.
        SecretEntity entity = secretRepository.findByRefIdAndProjectKeyAndEnvType(refId, projectKey, envType)
                .orElseThrow(() -> new IllegalArgumentException("Secret not found in scope"));
        return CryptoUtil.decrypt(entity.getEncryptedValue(), masterKey);
    }
}
