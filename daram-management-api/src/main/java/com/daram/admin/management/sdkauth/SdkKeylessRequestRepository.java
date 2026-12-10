package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface SdkKeylessRequestRepository extends JpaRepository<SdkKeylessRequestEntity, Long> {
    Optional<SdkKeylessRequestEntity> findByProjectKeyAndEnvTypeAndInstanceIdAndPathGroup(
            String projectKey, EnvironmentType envType, String instanceId, String pathGroup);

    List<SdkKeylessRequestEntity> findByProjectKeyAndLastSeenAtAfterOrderByLastSeenAtDesc(String projectKey, Instant after);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from SdkKeylessRequestEntity r where r.lastSeenAt < :cutoff")
    int deleteByLastSeenAtBefore(@Param("cutoff") Instant cutoff);
}
