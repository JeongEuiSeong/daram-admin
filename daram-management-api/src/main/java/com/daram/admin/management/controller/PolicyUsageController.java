package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.service.PolicyUsageService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/**
 * SDK 클라이언트별 정책 키 사용 현황(키 이름만). 접근 제어는 RbacAccessInterceptor 의
 * {projectKey} 경로 변수 규칙(멤버 + SUPER_ADMIN)이 담당한다.
 */
@RestController
@RequestMapping("/api/v1/projects/{projectKey}/policy-usage")
@RequiredArgsConstructor
public class PolicyUsageController {

    private final PolicyUsageService service;
    private final ProjectRepository projectRepository;

    @GetMapping
    public ResponseEntity<?> usage(@PathVariable("projectKey") String projectKey,
                                   @RequestParam("envType") EnvironmentType envType) {
        if (!projectRepository.existsByProjectKey(projectKey)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("status", 404, "error", "NOT_FOUND",
                    "message", "프로젝트를 찾을 수 없습니다: " + projectKey));
        }
        return ResponseEntity.ok(service.usage(projectKey, envType, Instant.now()));
    }
}
