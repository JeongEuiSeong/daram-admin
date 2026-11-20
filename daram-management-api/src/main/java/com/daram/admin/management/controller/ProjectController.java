package com.daram.admin.management.controller;

import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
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
            @RequestHeader(name = "X-Operator", defaultValue = "admin") String operator) {
        if (projectRepository.existsByProjectKey(request.getProjectKey())) {
            return ResponseEntity.badRequest().build();
        }
        ProjectEntity saved = projectRepository.save(request);
        auditLogService.log("CREATE_PROJECT", "Project", saved.getProjectKey(), operator, "Created project " + saved.getName());
        return ResponseEntity.ok(saved);
    }
}
