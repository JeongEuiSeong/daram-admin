package com.daram.admin.management.repository;

import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.domain.UserStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<UserEntity, Long> {
    Optional<UserEntity> findByUsername(String username);
    boolean existsByUsername(String username);
    List<UserEntity> findByGroupId(Long groupId);
    List<UserEntity> findByStatus(UserStatus status);
}
