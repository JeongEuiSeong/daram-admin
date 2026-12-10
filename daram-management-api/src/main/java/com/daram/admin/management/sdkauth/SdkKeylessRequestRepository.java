package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface SdkKeylessRequestRepository extends JpaRepository<SdkKeylessRequestEntity, Long> {
    Optional<SdkKeylessRequestEntity> findByProjectKeyAndEnvTypeAndInstanceIdAndPathGroup(
            String projectKey, EnvironmentType envType, String instanceId, String pathGroup);
}
