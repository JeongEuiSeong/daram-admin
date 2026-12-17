package com.daram.admin.management.security.policy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class TemporaryPasswordGeneratorTest {

    @Test
    @DisplayName("임시 비밀번호는 16자이고 항상 복잡도 규칙을 통과하며 매번 다르다")
    void generatedPasswordsPassValidator() {
        TemporaryPasswordGenerator generator = new TemporaryPasswordGenerator();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String pw = generator.generate();
            assertThat(pw).hasSize(16);
            PasswordValidator.validate(pw, "someuser");
            seen.add(pw);
        }
        assertThat(seen).hasSize(1000);
    }
}
