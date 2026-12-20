package com.daram.admin.management.repository;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.BatchJobExecutionEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface BatchJobExecutionRepository extends JpaRepository<BatchJobExecutionEntity, Long>,
        JpaSpecificationExecutor<BatchJobExecutionEntity> {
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

    /** 기간 [from, to) 에 시작한 실행 전부(요약 집계용). */
    List<BatchJobExecutionEntity> findByProjectKeyAndEnvTypeAndStartedAtGreaterThanEqualAndStartedAtLessThan(
            String projectKey, EnvironmentType envType, Instant from, Instant to);

    /** 시작 시각과 무관하게 지금 RUNNING 인 실행 전부. */
    List<BatchJobExecutionEntity> findByProjectKeyAndEnvTypeAndStatus(
            String projectKey, EnvironmentType envType, BatchExecutionStatus status);

    /** 잡마다 가장 최근에 시작한 실행(같은 시각이 여럿이면 모두). 호출자가 id 로 하나를 고른다. */
    @Query("select e from BatchJobExecutionEntity e where e.projectKey = :projectKey and e.envType = :envType "
            + "and e.startedAt = (select max(x.startedAt) from BatchJobExecutionEntity x "
            + "where x.projectKey = e.projectKey and x.envType = e.envType and x.jobKey = e.jobKey)")
    List<BatchJobExecutionEntity> findLatestPerJob(@Param("projectKey") String projectKey,
                                                    @Param("envType") EnvironmentType envType);
}
