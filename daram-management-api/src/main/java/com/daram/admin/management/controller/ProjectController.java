package com.daram.admin.management.controller;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.security.SessionUsers;
import com.daram.admin.management.security.project.ProjectAccessService;
import com.daram.admin.management.security.project.ProjectAgnostic;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 프로젝트 목록/단건. 단건은 경로 {projectKey}로 멤버십 검사, 목록은 전역 허용 목록(GET).
 * 목록: SUPER_ADMIN 은 전체(status 포함), 그 외는 본인이 멤버인 ACTIVE 프로젝트만.
 * 프로젝트 생성은 관리 API(POST /api/v1/admin/projects, SUPER_ADMIN 전용)로 이동했다.
 */
@RestController
@ProjectAgnostic
@RequestMapping("/api/v1/projects")
@RequiredArgsConstructor
public class ProjectController {

    private final ProjectRepository projectRepository;
    private final ProjectAccessService projectAccessService;

    @GetMapping
    public List<ProjectEntity> listProjects(HttpServletRequest request) {
        AuthDto.LoginSuccessResponse user = SessionUsers.current(request);
        if (user.getRole() == RoleType.SUPER_ADMIN) {
            return projectRepository.findAll();
        }
        return projectRepository.findByProjectKeyIn(projectAccessService.rolesOf(user.getUserId()).keySet());
    }

    @GetMapping("/{projectKey}")
    public ResponseEntity<ProjectEntity> getProject(@PathVariable("projectKey") String projectKey,
                                                    HttpServletRequest request) {
        AuthDto.LoginSuccessResponse user = SessionUsers.current(request);
        if (user.getRole() != RoleType.SUPER_ADMIN
                && projectAccessService.roleOf(user.getUserId(), projectKey).isEmpty()) {
            return ResponseEntity.status(403).build();
        }
        return projectRepository.findByProjectKey(projectKey)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
