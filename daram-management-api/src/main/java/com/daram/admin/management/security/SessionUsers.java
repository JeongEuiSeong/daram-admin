package com.daram.admin.management.security;

import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/** 세션에서 현재 로그인 사용자를 꺼내는 헬퍼. */
public final class SessionUsers {

    private SessionUsers() {
    }

    public static AuthDto.LoginSuccessResponse current(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object user = session != null ? session.getAttribute(AuthService.SESSION_USER_KEY) : null;
        if (!(user instanceof AuthDto.LoginSuccessResponse login)) {
            throw new IllegalStateException("로그인 세션이 없습니다.");
        }
        return login;
    }

    public static String currentUsername(HttpServletRequest request) {
        return current(request).getUsername();
    }
}
