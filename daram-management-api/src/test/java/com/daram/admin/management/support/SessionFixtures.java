package com.daram.admin.management.support;

import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.service.AuthService;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.mock.web.MockHttpSession;

/**
 * 테스트용 로그인 세션 생성기. 실제 로그인(2단계 완료)이 세션에 저장하는 것과 동일한
 * {@code AuthDto.LoginSuccessResponse}를 {@link AuthService#buildSessionUser}로 만들어 넣는다.
 * 사용: 테스트 클래스에 {@code @Import(SessionFixtures.class)} 후 주입.
 */
@TestComponent
public class SessionFixtures {

    private final AuthService authService;
    private final UserRepository userRepository;

    public SessionFixtures(AuthService authService, UserRepository userRepository) {
        this.authService = authService;
        this.userRepository = userRepository;
    }

    public MockHttpSession loginAs(String username) {
        UserEntity user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("테스트 사용자 없음: " + username));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(AuthService.SESSION_USER_KEY, authService.buildSessionUser(user));
        return session;
    }
}
