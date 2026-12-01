package com.daram.admin.management.repository;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.BatchJobEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface BatchJobRepository extends JpaRepository<BatchJobEntity, Long> {
    List<BatchJobEntity> findByProjectKeyAndEnvTypeOrderByJobKeyAsc(String projectKey, EnvironmentType envType);
    Optional<BatchJobEntity> findByProjectKeyAndEnvTypeAndJobKey(String projectKey, EnvironmentType envType, String jobKey);
    boolean existsByProjectKeyAndEnvTypeAndJobKey(String projectKey, EnvironmentType envType, String jobKey);
}
