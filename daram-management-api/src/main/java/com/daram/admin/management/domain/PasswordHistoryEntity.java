package com.daram.admin.management.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/** 사용자가 쓴 비밀번호의 BCrypt 해시 이력 (사용자별 최근 5개). 해시 문자열에 솔트가 들어 있다. */
@Entity
@Table(name = "password_history")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PasswordHistoryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "password_hash", nullable = false, length = 128)
    private String passwordHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
