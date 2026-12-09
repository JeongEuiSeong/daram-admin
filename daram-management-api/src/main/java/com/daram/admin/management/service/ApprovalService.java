package com.daram.admin.management.service;

import com.daram.admin.common.enums.DraftStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.ConfigurationDraftEntity;
import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.repository.ConfigurationDraftRepository;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.security.project.ProjectAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final ConfigurationDraftRepository draftRepository;
    private final UserRepository userRepository;
    private final ProjectAccessService projectAccessService;
    private final ProjectMemberRepository memberRepository;

    @Transactional
    public ConfigurationDraftEntity requestApproval(String projectKey, EnvironmentType envType, String requester) {
        ConfigurationDraftEntity draft = draftRepository.findByProjectKeyAndEnvType(projectKey, envType)
                .orElseThrow(() -> new IllegalArgumentException("Draft not found for " + projectKey + " / " + envType));

        if (draft.getStatus() != DraftStatus.VALIDATED) {
            throw new IllegalStateException("Draft must be in VALIDATED state to request approval. Current: " + draft.getStatus());
        }

        draft.setStatus(DraftStatus.PENDING_APPROVAL);
        draft.setCreatedBy(requester);
        return draftRepository.save(draft);
    }

    @Transactional
    public ConfigurationDraftEntity approve(String projectKey, EnvironmentType envType, String approver) {
        ConfigurationDraftEntity draft = draftRepository.findByProjectKeyAndEnvType(projectKey, envType)
                .orElseThrow(() -> new IllegalArgumentException("Draft not found for " + projectKey + " / " + envType));

        if (draft.getStatus() != DraftStatus.PENDING_APPROVAL) {
            throw new IllegalStateException("Draft is not in PENDING_APPROVAL status. Current: " + draft.getStatus());
        }

        assertCanDecide(draft, projectKey, approver);

        draft.setStatus(DraftStatus.APPROVED);
        draft.setApprovedBy(approver);
        return draftRepository.save(draft);
    }

    @Transactional
    public ConfigurationDraftEntity reject(String projectKey, EnvironmentType envType, String approver, String reason) {
        ConfigurationDraftEntity draft = draftRepository.findByProjectKeyAndEnvType(projectKey, envType)
                .orElseThrow(() -> new IllegalArgumentException("Draft not found for " + projectKey + " / " + envType));

        assertCanDecide(draft, projectKey, approver);

        draft.setStatus(DraftStatus.REJECTED);
        draft.setApprovedBy(approver);
        draft.setValidationError("Rejected by " + approver + ": " + reason);
        return draftRepository.save(draft);
    }

    /**
     * 승인/반려 자격: (1) 요청자 본인은 SUPER_ADMIN 포함 예외 없이 금지(PRD 5.3 & 13.2),
     * (2) SUPER_ADMIN 또는 해당 프로젝트(ACTIVE)의 OPERATOR만 허용. 서버 측 2차 방어선.
     */
    private void assertCanDecide(ConfigurationDraftEntity draft, String projectKey, String approver) {
        if (draft.getCreatedBy() != null && draft.getCreatedBy().equalsIgnoreCase(approver)) {
            throw new SecurityException("Self-approval is forbidden! Approver must be different from draft author.");
        }
        UserEntity user = userRepository.findByUsername(approver)
                .orElseThrow(() -> new SecurityException("승인 권한이 없습니다: 알 수 없는 사용자"));
        if (user.getRole() == RoleType.SUPER_ADMIN) {
            return;
        }
        boolean operator = projectAccessService.roleOf(user.getId(), projectKey)
                .filter(r -> r == ProjectRole.OPERATOR).isPresent();
        if (!operator) {
            throw new SecurityException("승인 권한이 없습니다: 프로젝트 OPERATOR 또는 SUPER_ADMIN만 승인/반려할 수 있습니다.");
        }
        // R10: 요청자가 직접 권한을 부여한 계정(요청자가 만든 부계정 등)은 요청자의 초안을 결정할 수 없다 (4-eyes 우회 방지)
        boolean grantedByRequester = draft.getCreatedBy() != null
                && memberRepository.findByProjectKeyAndUserId(projectKey, user.getId())
                .map(ProjectMemberEntity::getGrantedBy)
                .filter(g -> g.equalsIgnoreCase(draft.getCreatedBy())).isPresent();
        if (grantedByRequester) {
            throw new SecurityException("승인 권한이 없습니다: 요청자가 권한을 부여한 계정은 해당 요청자의 초안을 승인/반려할 수 없습니다.");
        }
    }
}
