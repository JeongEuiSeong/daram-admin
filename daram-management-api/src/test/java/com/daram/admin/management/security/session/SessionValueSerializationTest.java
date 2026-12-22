package com.daram.admin.management.security.session;

import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.service.AuthService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Spring Session JDBC 는 세션 값을 Java 직렬화로 저장한다. */
@SpringBootTest
@Transactional
class SessionValueSerializationTest {

    @Autowired private AuthService authService;
    @Autowired private UserRepository userRepository;

    @Test
    @DisplayName("buildSessionUser 결과는 모든 시드 사용자에 대해 직렬화 왕복된다")
    void buildSessionUser_결과는_모든_시드_사용자에_대해_직렬화_왕복된다() throws Exception {
        List<UserEntity> users = userRepository.findAll();
        assertThat(users).isNotEmpty();
        for (UserEntity user : users) {
            AuthDto.LoginSuccessResponse original = authService.buildSessionUser(user);

            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
                out.writeObject(original);
            }
            Object restored;
            try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                restored = in.readObject();
            }
            assertThat(restored).as(user.getUsername()).isEqualTo(original);
        }
    }
}
