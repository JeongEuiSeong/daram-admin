package com.daram.admin.management.dto;

import com.daram.admin.management.domain.ProjectRole;

import java.time.Instant;

/** 프로젝트 멤버 관리 API DTO. */
public final class ProjectMemberDto {

    private ProjectMemberDto() {
    }

    public record MemberDto(Long userId, String username, String email, ProjectRole role,
                            String grantedBy, Instant updatedAt) {
    }

    /** 아이디 정확 일치 검색 결과: 존재 여부 외 정보(이메일·상태·다른 프로젝트 역할)는 노출하지 않는다. */
    public record UserLookupDto(Long id, String username) {
    }

    /** 신규 멤버 추가 (아이디 정확 일치). */
    public record AddMemberRequest(String username, ProjectRole role) {
    }

    /** 기존 멤버 역할 변경. */
    public record ChangeRoleRequest(ProjectRole role) {
    }
}
