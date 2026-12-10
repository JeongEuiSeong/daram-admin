package com.daram.admin.management.controller;

import com.daram.admin.management.dto.SdkClientDto.MemberView;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.sdkauth.SdkClientEntity;
import com.daram.admin.management.sdkauth.SdkClientRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.Map;

/**
 * 프로젝트 멤버(VIEWER 이상)용 SDK 클라이언트 읽기 전용 목록. 키 접두부/해시/원문 등 키 정보는 담지 않는다.
 * 접근 제어는 RbacAccessInterceptor 의 {projectKey} 경로 변수 규칙(멤버 + SUPER_ADMIN)이 담당한다.
 */
@RestController
@RequestMapping("/api/v1/projects/{projectKey}/sdk-clients")
@RequiredArgsConstructor
public class SdkClientViewController {

    private final SdkClientRepository clientRepository;
    private final ProjectRepository projectRepository;

    @GetMapping
    public ResponseEntity<?> list(@PathVariable("projectKey") String projectKey) {
        if (!projectRepository.existsByProjectKey(projectKey)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("status", 404, "error", "NOT_FOUND",
                    "message", "프로젝트를 찾을 수 없습니다: " + projectKey));
        }
        return ResponseEntity.ok(clientRepository.findByProjectKey(projectKey).stream()
                .sorted(Comparator.comparing(SdkClientEntity::getId))
                .map(c -> new MemberView(c.getEnvType(), c.getClientName(), c.getStatus().name(), c.getLastUsedAt()))
                .toList());
    }
}
