package com.daram.admin.management.service;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.domain.UserStatus;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.security.policy.PasswordValidator;
import com.daram.admin.management.security.totp.TotpUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class AuthServiceTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private UserRepository userRepository;

    @Test
    @DisplayName("비밀번호 복잡도 검증 - 8자 미만, 3종류 미조합, 반복문자, 아이디 포함 차단")
    void passwordComplexityValidation() {
        // 8자 미만
        assertThatThrownBy(() -> PasswordValidator.validate("Aa1!", "user1"))
                .isInstanceOf(IllegalArgumentException.class);

        // 3종류 미조합 (숫자+영문소문자만)
        assertThatThrownBy(() -> PasswordValidator.validate("abcdef1234", "user1"))
                .isInstanceOf(IllegalArgumentException.class);

        // 아이디 포함
        assertThatThrownBy(() -> PasswordValidator.validate("user1Pass2026!#", "user1"))
                .isInstanceOf(IllegalArgumentException.class);

        // 3자리 동일 문자 반복 (111)
        assertThatThrownBy(() -> PasswordValidator.validate("Aa111!@#test", "user1"))
                .isInstanceOf(IllegalArgumentException.class);

        // 정상 조합 통과 (아이디 미포함)
        PasswordValidator.validate("DaramSec2026!#", "admin");
    }

    @Test
    @DisplayName("로그인 1단계: 5회 연속 패스워드 실패 시 즉시 LOCKED 전환")
    void login5TimesFailedLocked() {
        MockHttpServletRequest request = new MockHttpServletRequest();

        // 1~4회 실패 시 실패 카운트 증가
        for (int i = 1; i <= 4; i++) {
            final int count = i;
            assertThatThrownBy(() -> authService.loginStep1(new AuthDto.LoginRequest("operator1", "WrongPw123!"), request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(count + "/5회");
        }

        // 5회째 실패 -> 계정 LOCKED 잠금 예외 발생!
        assertThatThrownBy(() -> authService.loginStep1(new AuthDto.LoginRequest("operator1", "WrongPw123!"), request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("비밀번호 5회 연속 오류로 계정이 잠겼습니다");

        UserEntity user = userRepository.findByUsername("operator1").orElseThrow();
        assertThat(user.getStatus()).isEqualTo(UserStatus.LOCKED);
        assertThat(user.getFailedLoginAttempts()).isEqualTo(5);
        assertThat(user.getLockedAt()).isNotNull();

        // 잠긴 상태에서 다시 올바른 패스워드를 넣어도 잠김으로 차단
        assertThatThrownBy(() -> authService.loginStep1(new AuthDto.LoginRequest("operator1", "Operator2026!#"), request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("계정이 잠겼습니다");
    }

    @Test
    @DisplayName("로그인 1단계: 90일 장기 미로그인 사용자 DORMANT 전환 및 로그인 차단")
    void login90DaysDormantBlocked() {
        MockHttpServletRequest request = new MockHttpServletRequest();

        // dormant_user는 last_login_at이 100일 전
        assertThatThrownBy(() -> authService.loginStep1(new AuthDto.LoginRequest("dormant_user", "Dormant2026!#"), request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("90일 동안 로그인하지 않아");

        UserEntity user = userRepository.findByUsername("dormant_user").orElseThrow();
        assertThat(user.getStatus()).isEqualTo(UserStatus.DORMANT);
    }

    @Test
    @DisplayName("로그인 2단계: Google OTP 정상 검증 시 세션 생성 및 실패 횟수 리셋")
    void loginStep2TotpSuccess() {
        MockHttpServletRequest request = new MockHttpServletRequest();

        // 1단계 통과
        AuthDto.Step1Response step1 = authService.loginStep1(new AuthDto.LoginRequest("admin", "DaramMaster2026!#"), request);
        assertThat(step1.getStep()).isIn("REQUIRE_OTP", "REQUIRE_OTP_SETUP");

        UserEntity admin = userRepository.findByUsername("admin").orElseThrow();

        // 정상 TOTP 코드 생성
        int currentCode = TotpUtil.generateCurrentCode(admin.getOtpSecret());
        String codeStr = String.format("%06d", currentCode);

        // 2단계 검증
        AuthDto.LoginSuccessResponse success = authService.verifyOtpAndCompleteLogin(
                new AuthDto.TotpVerifyRequest("admin", codeStr), request);

        assertThat(success).isNotNull();
        assertThat(success.getUsername()).isEqualTo("admin");
        assertThat(success.getRole()).isEqualTo(RoleType.SUPER_ADMIN);
        assertThat(success.getAllowedMenus()).isNotEmpty();

        // 세션에 저장 확인
        Object sessionUser = request.getSession().getAttribute(AuthService.SESSION_USER_KEY);
        assertThat(sessionUser).isNotNull();

        // 실패 카운트 리셋 확인
        admin = userRepository.findByUsername("admin").orElseThrow();
        assertThat(admin.getFailedLoginAttempts()).isEqualTo(0);
        assertThat(admin.getLastLoginAt()).isNotNull();
    }

    @Test
    @DisplayName("로그인 2단계: 1단계(비밀번호)를 거치지 않으면 OTP가 맞아도 거부하고 실패 횟수도 건드리지 않는다")
    void loginStep2WithoutPasswordStepRejected() {
        MockHttpServletRequest request = new MockHttpServletRequest();

        assertThatThrownBy(() -> authService.verifyOtpAndCompleteLogin(
                new AuthDto.TotpVerifyRequest("admin", currentOtp("admin")), request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("비밀번호");

        assertThat(request.getSession(false)).isNull();
        assertThat(userRepository.findByUsername("admin").orElseThrow().getFailedLoginAttempts()).isZero();
    }

    @Test
    @DisplayName("로그인 2단계: 1단계를 통과한 계정과 다른 계정으로는 로그인할 수 없다")
    void loginStep2WithDifferentUserRejected() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        authService.loginStep1(new AuthDto.LoginRequest("viewer1", "Viewer2026!#"), request);

        assertThatThrownBy(() -> authService.verifyOtpAndCompleteLogin(
                new AuthDto.TotpVerifyRequest("admin", currentOtp("admin")), request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("비밀번호");

        assertThat(request.getSession().getAttribute(AuthService.SESSION_USER_KEY)).isNull();
    }

    @Test
    @DisplayName("로그인 2단계: 한 번 쓴 1단계 통과 기록으로 다시 로그인할 수 없다")
    void loginStep2CannotReusePasswordStep() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        authService.loginStep1(new AuthDto.LoginRequest("admin", "DaramMaster2026!#"), request);
        authService.verifyOtpAndCompleteLogin(new AuthDto.TotpVerifyRequest("admin", currentOtp("admin")), request);

        assertThatThrownBy(() -> authService.verifyOtpAndCompleteLogin(
                new AuthDto.TotpVerifyRequest("admin", currentOtp("admin")), request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("비밀번호");
    }

    @Test
    @DisplayName("로그인 성공 시 세션 ID를 새로 발급한다 (세션 고정 방지)")
    void loginSuccessChangesSessionId() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        authService.loginStep1(new AuthDto.LoginRequest("admin", "DaramMaster2026!#"), request);
        String before = request.getSession().getId();

        authService.verifyOtpAndCompleteLogin(new AuthDto.TotpVerifyRequest("admin", currentOtp("admin")), request);

        assertThat(request.getSession().getId()).isNotEqualTo(before);
    }

    private String currentOtp(String username) {
        String secret = userRepository.findByUsername(username).orElseThrow().getOtpSecret();
        return String.format("%06d", TotpUtil.generateCurrentCode(secret));
    }

    @Test
    @DisplayName("최고 관리자의 잠금 해제 (Unlock): LOCKED 계정을 ACTIVE로 복구")
    void unlockLockedUserBySuperAdmin() {
        UserEntity lockedUser = userRepository.findByUsername("locked_user").orElseThrow();
        assertThat(lockedUser.getStatus()).isEqualTo(UserStatus.LOCKED);

        // 최고관리자가 잠금 해제
        authService.unlockUser(lockedUser.getId(), "admin");

        UserEntity unlocked = userRepository.findByUsername("locked_user").orElseThrow();
        assertThat(unlocked.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(unlocked.getFailedLoginAttempts()).isEqualTo(0);
        assertThat(unlocked.getLockedAt()).isNull();

        // 일반 사용자가 해제 시도 시 403 SecurityException
        assertThatThrownBy(() -> authService.unlockUser(lockedUser.getId(), "operator1"))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("최고 관리자");
    }
}
