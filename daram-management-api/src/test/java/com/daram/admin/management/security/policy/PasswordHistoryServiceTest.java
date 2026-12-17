package com.daram.admin.management.security.policy;

import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.repository.PasswordHistoryRepository;
import com.daram.admin.management.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class PasswordHistoryServiceTest {

    @Autowired private PasswordHistoryService historyService;
    @Autowired private PasswordHistoryRepository historyRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    /** 비밀번호를 바꾼 것처럼 현재 해시와 이력을 함께 갱신한다. */
    private void setPassword(UserEntity user, String raw) {
        String hash = passwordEncoder.encode(raw);
        user.setPasswordHash(hash);
        userRepository.save(user);
        historyService.record(user.getId(), hash);
    }

    @Test
    @DisplayName("최근 5개(현재 포함) 중 하나와 같으면 거부하고, 6번째 이전 비밀번호는 허용한다")
    void rejectsAnyOfLastFive() {
        UserEntity user = userRepository.findByUsername("operator1").orElseThrow();
        for (int i = 1; i <= 6; i++) {
            setPassword(user, "HistoryPw" + i + "!#");
        }

        for (int i = 2; i <= 6; i++) {
            String reused = "HistoryPw" + i + "!#";
            assertThatThrownBy(() -> historyService.assertNotReused(user, reused))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("최근 사용한 비밀번호");
        }
        historyService.assertNotReused(user, "HistoryPw1!#");
    }

    @Test
    @DisplayName("사용자별 이력은 최근 5개만 남긴다")
    void keepsOnlyFive() {
        UserEntity user = userRepository.findByUsername("operator1").orElseThrow();
        for (int i = 1; i <= 7; i++) {
            setPassword(user, "HistoryPw" + i + "!#");
        }
        assertThat(historyRepository.countByUserId(user.getId())).isEqualTo(5);
    }

    @Test
    @DisplayName("이력이 없는 계정도 현재 비밀번호와 같으면 거부하고, 새 비밀번호는 허용한다")
    void currentPasswordCountsEvenWithoutHistory() {
        UserEntity user = userRepository.findByUsername("operator1").orElseThrow();
        user.setPasswordHash(passwordEncoder.encode("CurrentOnly2026!#"));
        userRepository.save(user);

        assertThatThrownBy(() -> historyService.assertNotReused(user, "CurrentOnly2026!#"))
                .isInstanceOf(IllegalArgumentException.class);
        historyService.assertNotReused(user, "BrandNew2026!#");
    }
}
