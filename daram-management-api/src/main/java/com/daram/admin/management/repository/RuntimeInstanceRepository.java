package com.daram.admin.management.repository;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.RuntimeInstanceEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface RuntimeInstanceRepository extends JpaRepository<RuntimeInstanceEntity, Long> {
    Optional<RuntimeInstanceEntity> findByInstanceId(String instanceId);
    List<RuntimeInstanceEntity> findByProjectKeyAndEnvType(String projectKey, EnvironmentType envType);

    List<RuntimeInstanceEntity> findByProjectKeyAndEnvTypeAndLastHeartbeatAtAfter(
            String projectKey, EnvironmentType envType, java.time.Instant after);

    boolean existsByProjectKeyAndLastHeartbeatAtAfter(String projectKey, java.time.Instant since);
}
