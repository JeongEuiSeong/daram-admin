package com.daram.admin.management.mcpkey;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class McpKeyRepositoryTest {

    @Autowired
    private McpKeyRepository repository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager em;

    private UserEntity newUser(String username) {
        return userRepository.save(UserEntity.builder()
                .username(username).passwordHash("x").email(username + "@example.com").role(RoleType.VIEWER).build());
    }

    private McpKeyEntity newKey(Long userId, String prefix) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        return repository.save(McpKeyEntity.builder()
                .userId(userId).name("보고서용").keyPrefix(prefix).keyHash("a".repeat(64))
                .scopes(Set.of("reports:read")).projectKeys(Set.of("ysg", "daram"))
                .status(McpKeyStatus.ACTIVE).createdAt(now).expiresAt(now.plus(30, ChronoUnit.DAYS)).build());
    }

    @Test
    @DisplayName("프로젝트와 범위가 저장 후 다시 읽어도 같다")
    void projectsAndScopesRoundTrip() {
        UserEntity user = newUser("mcp-roundtrip");
        McpKeyEntity saved = newKey(user.getId(), "abcd1234");
        em.flush();
        em.clear();

        McpKeyEntity found = repository.findByKeyPrefix("abcd1234").orElseThrow();
        assertThat(found.getId()).isEqualTo(saved.getId());
        assertThat(found.getProjectKeys()).containsExactlyInAnyOrder("ysg", "daram");
        assertThat(found.getScopes()).containsExactly("reports:read");
        assertThat(repository.findByUserIdOrderByCreatedAtDesc(user.getId())).hasSize(1);
        assertThat(repository.countByUserIdAndStatusAndExpiresAtAfter(
                user.getId(), McpKeyStatus.ACTIVE, Instant.now())).isEqualTo(1);
    }

    @Test
    @DisplayName("사용자를 삭제하면 키도 함께 지워진다")
    void deletingUserCascadesKeys() {
        UserEntity user = newUser("mcp-cascade");
        newKey(user.getId(), "efgh5678");
        em.flush();
        assertThat(repository.countByUserId(user.getId())).isEqualTo(1);

        em.createNativeQuery("delete from users where id = :id").setParameter("id", user.getId()).executeUpdate();
        em.clear();

        assertThat(repository.countByUserId(user.getId())).isZero();
    }
}
