package com.daram.admin.management.repository;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.BatchJobEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface BatchJobRepository extends JpaRepository<BatchJobEntity, Long> {
    List<BatchJobEntity> findByProjectKeyAndEnvTypeOrderByJobKeyAsc(String projectKey, EnvironmentType envType);
    Optional<BatchJobEntity> findByProjectKeyAndEnvTypeAndJobKey(String projectKey, EnvironmentType envType, String jobKey);
    boolean existsByProjectKeyAndEnvTypeAndJobKey(String projectKey, EnvironmentType envType, String jobKey);

    /** 프로젝트별로 배치 잡이 등록된 환경. 행은 [projectKey, envType]. */
    @Query("select distinct j.projectKey, j.envType from BatchJobEntity j where j.projectKey in :projectKeys")
    List<Object[]> findRegisteredEnvs(@Param("projectKeys") Collection<String> projectKeys);
}
