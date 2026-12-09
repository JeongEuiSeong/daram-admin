package com.daram.admin.management.repository;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.BatchJobExecutionEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface BatchJobExecutionRepository extends JpaRepository<BatchJobExecutionEntity, Long> {
    Optional<BatchJobExecutionEntity> findByExecutionId(String executionId);

    Optional<BatchJobExecutionEntity> findByExecutionIdAndProjectKeyAndEnvType(
            String executionId, String projectKey, EnvironmentType envType);

    List<BatchJobExecutionEntity> findByProjectKeyAndEnvTypeOrderByStartedAtDesc(
            String projectKey, EnvironmentType envType, Pageable pageable);

    List<BatchJobExecutionEntity> findByProjectKeyAndEnvTypeAndJobKeyOrderByStartedAtDesc(
            String projectKey, EnvironmentType envType, String jobKey, Pageable pageable);

    Optional<BatchJobExecutionEntity> findTopByProjectKeyAndEnvTypeAndJobKeyOrderByStartedAtDesc(
            String projectKey, EnvironmentType envType, String jobKey);

    boolean existsByProjectKeyAndStatus(String projectKey, BatchExecutionStatus status);

    List<BatchJobExecutionEntity> findByStatusAndStartedAtBefore(BatchExecutionStatus status, Instant cutoff);
}
