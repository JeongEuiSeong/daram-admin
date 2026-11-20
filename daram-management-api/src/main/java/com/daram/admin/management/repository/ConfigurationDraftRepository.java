package com.daram.admin.management.repository;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.ConfigurationDraftEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ConfigurationDraftRepository extends JpaRepository<ConfigurationDraftEntity, Long> {
    Optional<ConfigurationDraftEntity> findByProjectKeyAndEnvType(String projectKey, EnvironmentType envType);
}
