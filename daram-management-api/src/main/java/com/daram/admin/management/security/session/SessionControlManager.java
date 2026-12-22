package com.daram.admin.management.security.session;

import jakarta.servlet.http.HttpSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 금융권 수준 동시 접속(중복 로그인) 제어 매니저
 * - 동일 사용자 ID로 신규 로그인 시, 기존에 접속 중이던 세션을 즉각 강제 만료시킵니다.
 *
 * <p>Spring Session JDBC 가 켜져 있으면(운영) 세션 저장소의 사용자 이름 색인
 * ({@link FindByIndexNameSessionRepository#PRINCIPAL_NAME_INDEX_NAME})으로 모든 인스턴스의 세션을 찾아 지운다.
 * pod 메모리에는 아무것도 두지 않는다. 저장소가 없을 때(Spring Session 을 끈 테스트)만 기존 메모리 맵으로 동작한다.
 */
@Component
@Slf4j
public class SessionControlManager {

    private final FindByIndexNameSessionRepository<? extends Session> repository;

    /** 저장소가 없을 때만 쓰는 username -> 활성 HttpSession. 저장소가 있으면 null. */
    private final Map<String, HttpSession> activeUserSessions;

    public SessionControlManager(ObjectProvider<FindByIndexNameSessionRepository<? extends Session>> repository) {
        this.repository = repository.getIfAvailable();
        this.activeUserSessions = this.repository == null ? new ConcurrentHashMap<>() : null;
    }

    /**
     * 신규 세션 등록 및 기존 세션 강제 종료.
     * 저장소 모드에서는 새 세션에 사용자 이름 색인을 먼저 쓰고(즉시 저장), 그 사용자의 다른 세션을 모두 지운다.
     */
    public void registerSession(String username, HttpSession newSession) {
        if (repository != null) {
            newSession.setAttribute(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, username);
            String currentId = newSession.getId();
            for (String sessionId : sessionIdsOf(username)) {
                if (!sessionId.equals(currentId)) {
                    repository.deleteById(sessionId);
                    log.warn("[중복 로그인 차단] 사용자 '{}'의 이전 세션({})이 신규 로그인에 의해 강제 만료되었습니다.",
                            username, sessionId);
                }
            }
            return;
        }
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
     * 로그아웃 또는 세션 종료 시 제거. 저장소 모드에서는 로그아웃의 {@code invalidate()} 가 저장소에서 지우므로 할 일이 없다.
     */
    public void removeSession(String username) {
        if (repository != null) {
            return;
        }
        if (username != null) {
            activeUserSessions.remove(username);
        }
    }

    /**
     * 특정 사용자 세션 강제 만료 (관리자가 퇴사/계정 잠금 처리 시 즉시 세션 차단). 저장소 모드에서는 모든 인스턴스의 세션이 대상이다.
     */
    public void forceExpireUser(String username) {
        if (repository != null) {
            if (username == null) {
                return;
            }
            Set<String> ids = sessionIdsOf(username);
            ids.forEach(repository::deleteById);
            if (!ids.isEmpty()) {
                log.info("[관리자 강제 퇴출] 사용자 '{}'의 활성 세션 {}개를 즉각 파기했습니다.", username, ids.size());
            }
            return;
        }
        HttpSession session = activeUserSessions.remove(username);
        if (session != null) {
            try {
                session.invalidate();
                log.info("[관리자 강제 퇴출] 사용자 '{}'의 활성 세션을 즉각 파기했습니다.", username);
            } catch (IllegalStateException ignored) {}
        }
    }

    private Set<String> sessionIdsOf(String username) {
        return Set.copyOf(repository.findByPrincipalName(username).keySet());
    }
}
