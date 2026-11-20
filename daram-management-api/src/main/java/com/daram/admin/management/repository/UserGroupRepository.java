package com.daram.admin.management.repository;

import com.daram.admin.management.domain.UserGroupEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UserGroupRepository extends JpaRepository<UserGroupEntity, Long> {
    Optional<UserGroupEntity> findByGroupCode(String groupCode);
}
