package com.daram.admin.management.controller;

import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.security.project.ProjectAgnostic;
import com.daram.admin.management.security.SessionUsers;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 프로젝트 목록/단건. 단건은 경로 {projectKey}로 멤버십 검사, 목록은 전역 허용 목록(GET).
 * POST는 전역 허용 목록에 없으므로 SUPER_ADMIN 전용.
 */
@RestController
@ProjectAgnostic
@RequestMapping("/api/v1/projects")
@RequiredArgsConstructor
public class ProjectController {

    private final ProjectRepository projectRepository;
    private final AuditLogService auditLogService;

    @GetMapping
    public List<ProjectEntity> listProjects() {
        return projectRepository.findAll();
    }

    @GetMapping("/{projectKey}")
    public ResponseEntity<ProjectEntity> getProject(@PathVariable("projectKey") String projectKey) {
        return projectRepository.findByProjectKey(projectKey)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    public ResponseEntity<ProjectEntity> createProject(
            @RequestBody ProjectEntity request,
            HttpServletRequest httpRequest) {
        String operator = SessionUsers.currentUsername(httpRequest);
        if (projectRepository.existsByProjectKey(request.getProjectKey())) {
            return ResponseEntity.badRequest().build();
        }
        ProjectEntity saved = projectRepository.save(request);
        auditLogService.log("CREATE_PROJECT", "Project", saved.getProjectKey(), operator, "Created project " + saved.getName());
        return ResponseEntity.ok(saved);
    }
}
