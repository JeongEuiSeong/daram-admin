package com.daram.admin.management.sdkauth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface SdkClientKeyRepository extends JpaRepository<SdkClientKeyEntity, Long> {
    Optional<SdkClientKeyEntity> findByKeyPrefix(String keyPrefix);

    List<SdkClientKeyEntity> findByClientId(Long clientId);

    List<SdkClientKeyEntity> findByClientIdIn(java.util.Collection<Long> clientIds);

    /** 조건부 갱신: 다른 트랜잭션의 폐기/교체 결과(status, expires_at)를 덮어쓰지 않도록 last_used_at 만 쓴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update SdkClientKeyEntity k set k.lastUsedAt = :now "
            + "where k.id = :id and (k.lastUsedAt is null or k.lastUsedAt <= :threshold)")
    int touchLastUsed(@Param("id") Long id, @Param("now") Instant now, @Param("threshold") Instant threshold);

    /** 만료된 RETIRING 키만 REVOKED 로 전환한다(이미 폐기됐거나 상태가 바뀌었으면 0건). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update SdkClientKeyEntity k set k.status = :revoked where k.id = :id and k.status = :retiring")
    int revokeIfRetiring(@Param("id") Long id, @Param("retiring") SdkKeyStatus retiring,
                         @Param("revoked") SdkKeyStatus revoked);
}
