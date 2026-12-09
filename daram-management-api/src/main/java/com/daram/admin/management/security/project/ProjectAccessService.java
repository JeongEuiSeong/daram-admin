package com.daram.admin.management.security.project;

import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 사용자의 프로젝트별 역할 조회. ACTIVE 프로젝트의 멤버십만 유효하며,
 * projectKey는 정규화 없이 그대로(대소문자 구분) 비교한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ProjectAccessService {

    private final ProjectMemberRepository memberRepository;
    private final ProjectRepository projectRepository;

    public Optional<ProjectRole> roleOf(Long userId, String projectKey) {
        if (userId == null || projectKey == null) {
            return Optional.empty();
        }
        Optional<ProjectMemberEntity> member = memberRepository.findByProjectKeyAndUserId(projectKey, userId);
        if (member.isEmpty()) {
            return Optional.empty();
        }
        return projectRepository.findByProjectKey(projectKey)
                .filter(p -> p.getStatus() == ProjectStatus.ACTIVE)
                .map(p -> member.get().getProjectRole());
    }

    public Map<String, ProjectRole> rolesOf(Long userId) {
        if (userId == null) {
            return Map.of();
        }
        List<ProjectMemberEntity> members = memberRepository.findByUserId(userId);
        if (members.isEmpty()) {
            return Map.of();
        }
        Set<String> activeKeys = projectRepository
                .findByProjectKeyIn(members.stream().map(ProjectMemberEntity::getProjectKey).toList())
                .stream()
                .filter(p -> p.getStatus() == ProjectStatus.ACTIVE)
                .map(ProjectEntity::getProjectKey)
                .collect(Collectors.toSet());
        Map<String, ProjectRole> result = new HashMap<>();
        for (ProjectMemberEntity m : members) {
            if (activeKeys.contains(m.getProjectKey())) {
                result.put(m.getProjectKey(), m.getProjectRole());
            }
        }
        return result;
    }

    public Set<String> operatorProjectKeys(Long userId) {
        return rolesOf(userId).entrySet().stream()
                .filter(e -> e.getValue() == ProjectRole.OPERATOR)
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    public boolean isOperatorAnywhere(Long userId) {
        return !operatorProjectKeys(userId).isEmpty();
    }
}
