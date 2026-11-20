package com.daram.admin.management.security.session;

import jakarta.servlet.http.HttpSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 금융권 수준 동시 접속(중복 로그인) 제어 매니저
 * - 동일 사용자 ID로 신규 로그인 시, 기존에 접속 중이던 세션을 즉각 강제 만료(Invalidate)시킵니다.
 */
@Component
@Slf4j
public class SessionControlManager {

    // username -> Active HttpSession
    private final Map<String, HttpSession> activeUserSessions = new ConcurrentHashMap<>();

    /**
     * 신규 세션 등록 및 기존 세션 강제 종료
     */
    public void registerSession(String username, HttpSession newSession) {
        HttpSession oldSession = activeUserSessions.put(username, newSession);
        if (oldSession != null && oldSession != newSession) {
            try {
                oldSession.invalidate();
                log.warn("[중복 로그인 차단] 사용자 '{}'의 이전 세션({})이 신규 로그인에 의해 강제 만료되었습니다.",
                        username, oldSession.getId());
            } catch (IllegalStateException ignored) {
                // 이미 만료된 세션
            }
        }
    }

    /**
     * 로그아웃 또는 세션 종료 시 제거
     */
    public void removeSession(String username) {
        if (username != null) {
            activeUserSessions.remove(username);
        }
    }

    /**
     * 특정 사용자 세션 강제 만료 (관리자가 퇴사/계정 잠금 처리 시 즉시 세션 차단)
     */
    public void forceExpireUser(String username) {
        HttpSession session = activeUserSessions.remove(username);
        if (session != null) {
            try {
                session.invalidate();
                log.info("[관리자 강제 퇴출] 사용자 '{}'의 활성 세션을 즉각 파기했습니다.", username);
            } catch (IllegalStateException ignored) {}
        }
    }
}
