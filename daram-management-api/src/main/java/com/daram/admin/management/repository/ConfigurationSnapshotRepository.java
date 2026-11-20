package com.daram.admin.management.repository;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.ConfigurationSnapshotEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ConfigurationSnapshotRepository extends JpaRepository<ConfigurationSnapshotEntity, Long> {
    Optional<ConfigurationSnapshotEntity> findBySnapshotId(String snapshotId);
    Optional<ConfigurationSnapshotEntity> findTopByProjectKeyAndEnvTypeOrderByVersionDesc(String projectKey, EnvironmentType envType);
    List<ConfigurationSnapshotEntity> findByProjectKeyAndEnvTypeOrderByVersionDesc(String projectKey, EnvironmentType envType);
    Optional<ConfigurationSnapshotEntity> findByProjectKeyAndEnvTypeAndVersion(String projectKey, EnvironmentType envType, Long version);
}
