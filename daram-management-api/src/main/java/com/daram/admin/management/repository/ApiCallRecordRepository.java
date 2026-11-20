package com.daram.admin.management.repository;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.ApiCallRecordEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface ApiCallRecordRepository extends JpaRepository<ApiCallRecordEntity, Long> {
    Page<ApiCallRecordEntity> findByProjectKeyAndEnvTypeOrderByCreatedAtDesc(String projectKey, EnvironmentType envType, Pageable pageable);
    List<ApiCallRecordEntity> findByCreatedAtBefore(Instant cutoff);
    long countByProjectKeyAndEnvType(String projectKey, EnvironmentType envType);
    long countByProjectKeyAndEnvTypeAndIsSuccessFalse(String projectKey, EnvironmentType envType);
}
