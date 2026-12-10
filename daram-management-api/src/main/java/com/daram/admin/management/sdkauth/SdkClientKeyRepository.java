package com.daram.admin.management.sdkauth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SdkClientKeyRepository extends JpaRepository<SdkClientKeyEntity, Long> {
    Optional<SdkClientKeyEntity> findByKeyPrefix(String keyPrefix);

    List<SdkClientKeyEntity> findByClientId(Long clientId);
}
