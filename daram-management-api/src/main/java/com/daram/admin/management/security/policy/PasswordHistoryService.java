package com.daram.admin.management.security.policy;

import com.daram.admin.management.domain.PasswordHistoryEntity;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.repository.PasswordHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 최근 비밀번호 재사용 금지. BCrypt 는 매번 다른 솔트를 쓰므로 해시끼리 비교할 수 없고,
 * 저장된 해시마다 {@link PasswordEncoder#matches} 로 새 비밀번호를 검사한다.
 */
@Service
@RequiredArgsConstructor
public class PasswordHistoryService {

    /** 재사용을 막는 최근 비밀번호 개수 (현재 비밀번호 포함) */
    public static final int HISTORY_SIZE = 5;

    private final PasswordHistoryRepository historyRepository;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    /** 새 비밀번호가 현재 비밀번호나 최근 이력과 같으면 IllegalArgumentException. */
    @Transactional(readOnly = true)
    public void assertNotReused(UserEntity user, String rawPassword) {
        Set<String> hashes = new LinkedHashSet<>();
        if (user.getPasswordHash() != null) {
            hashes.add(user.getPasswordHash());
        }
        historyRepository.findByUserIdOrderByCreatedAtDescIdDesc(user.getId()).stream()
                .limit(HISTORY_SIZE)
                .forEach(h -> hashes.add(h.getPasswordHash()));
        for (String hash : hashes) {
            if (passwordEncoder.matches(rawPassword, hash)) {
                throw new IllegalArgumentException("최근 사용한 비밀번호 " + HISTORY_SIZE + "개는 다시 쓸 수 없습니다.");
            }
        }
    }

    /** 이 사용자의 이력이 하나도 없을 때만 주어진 해시를 기록한다. */
    @Transactional
    public void recordIfAbsent(Long userId, String passwordHash) {
        if (passwordHash != null && historyRepository.countByUserId(userId) == 0) {
            record(userId, passwordHash);
        }
    }

    /** 새로 설정한 비밀번호 해시를 기록하고 최근 5개만 남긴다. */
    @Transactional
    public void record(Long userId, String passwordHash) {
        historyRepository.save(PasswordHistoryEntity.builder()
                .userId(userId)
                .passwordHash(passwordHash)
                .createdAt(Instant.now(clock))
                .build());
        List<PasswordHistoryEntity> all = historyRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId);
        if (all.size() > HISTORY_SIZE) {
            historyRepository.deleteAll(all.subList(HISTORY_SIZE, all.size()));
        }
    }
}
