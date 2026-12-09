package com.daram.admin.management.repository;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.SecretEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SecretRepository extends JpaRepository<SecretEntity, Long> {
    Optional<SecretEntity> findByRefId(String refId);
    Optional<SecretEntity> findByRefIdAndProjectKeyAndEnvType(String refId, String projectKey, EnvironmentType envType);
    Optional<SecretEntity> findByProjectKeyAndEnvTypeAndSecretKey(String projectKey, EnvironmentType envType, String secretKey);
    List<SecretEntity> findByProjectKeyAndEnvType(String projectKey, EnvironmentType envType);
}
