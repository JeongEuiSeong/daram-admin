package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SdkClientRepository extends JpaRepository<SdkClientEntity, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from SdkClientEntity c where c.id = :id")
    Optional<SdkClientEntity> findByIdForUpdate(@Param("id") Long id);

    boolean existsByProjectKeyAndEnvTypeAndClientName(String projectKey, EnvironmentType envType, String clientName);

    List<SdkClientEntity> findByProjectKey(String projectKey);
}
