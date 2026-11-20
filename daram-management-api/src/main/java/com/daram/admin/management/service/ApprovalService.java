package com.daram.admin.management.service;

import com.daram.admin.common.enums.DraftStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.ConfigurationDraftEntity;
import com.daram.admin.management.repository.ConfigurationDraftRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final ConfigurationDraftRepository draftRepository;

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

        // PRD 5.3 & 13.2: PROD는 작성자 본인의 승인을 금지한다.
        if (draft.getCreatedBy() != null && draft.getCreatedBy().equalsIgnoreCase(approver)) {
            throw new SecurityException("Self-approval is forbidden! Approver must be different from draft author.");
        }

        draft.setStatus(DraftStatus.APPROVED);
        draft.setApprovedBy(approver);
        return draftRepository.save(draft);
    }

    @Transactional
    public ConfigurationDraftEntity reject(String projectKey, EnvironmentType envType, String approver, String reason) {
        ConfigurationDraftEntity draft = draftRepository.findByProjectKeyAndEnvType(projectKey, envType)
                .orElseThrow(() -> new IllegalArgumentException("Draft not found for " + projectKey + " / " + envType));

        draft.setStatus(DraftStatus.REJECTED);
        draft.setApprovedBy(approver);
        draft.setValidationError("Rejected by " + approver + ": " + reason);
        return draftRepository.save(draft);
    }
}
