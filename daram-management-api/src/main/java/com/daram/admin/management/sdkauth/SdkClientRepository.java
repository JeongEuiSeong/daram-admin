package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface SdkClientRepository extends JpaRepository<SdkClientEntity, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from SdkClientEntity c where c.id = :id")
    Optional<SdkClientEntity> findByIdForUpdate(@Param("id") Long id);

    Optional<SdkClientEntity> findByProjectKeyAndEnvTypeAndClientName(String projectKey, EnvironmentType envType, String clientName);

    /** 이름 단위 잠금 조회(폐기된 이름 재등록 직렬화). 호출자는 잠금 후 refresh 로 최신 상태를 다시 읽어야 한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from SdkClientEntity c "
            + "where c.projectKey = :projectKey and c.envType = :envType and c.clientName = :clientName")
    Optional<SdkClientEntity> findByNameForUpdate(@Param("projectKey") String projectKey,
                                                  @Param("envType") EnvironmentType envType,
                                                  @Param("clientName") String clientName);

    List<SdkClientEntity> findByProjectKey(String projectKey);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update SdkClientEntity c set c.lastUsedAt = :now "
            + "where c.id = :id and (c.lastUsedAt is null or c.lastUsedAt <= :threshold)")
    int touchLastUsed(@Param("id") Long id, @Param("now") Instant now, @Param("threshold") Instant threshold);
}
