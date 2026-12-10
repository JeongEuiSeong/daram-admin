package com.daram.admin.management.service;

import com.daram.admin.common.enums.DraftStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.management.domain.ConfigurationDraftEntity;
import com.daram.admin.management.repository.ConfigurationDraftRepository;
import com.daram.admin.management.service.validator.StaticValidationService;
import com.daram.admin.management.service.validator.StaticValidationService.ValidationResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class DraftService {

    private final ConfigurationDraftRepository draftRepository;
    private final StaticValidationService validationService;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public ConfigurationDraftEntity getDraft(String projectKey, EnvironmentType envType) {
        return draftRepository.findByProjectKeyAndEnvType(projectKey, envType)
                .orElse(null);
    }

    @Transactional
    public ConfigurationDraftEntity saveOrUpdateDraft(String projectKey, EnvironmentType envType, ConfigurationSnapshot snapshot, String operator) {
        String json;
        try {
            json = objectMapper.writeValueAsString(snapshot);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize configuration", e);
        }

        Optional<ConfigurationDraftEntity> existingOpt = draftRepository.findByProjectKeyAndEnvType(projectKey, envType);
        ConfigurationDraftEntity draft;
        if (existingOpt.isPresent()) {
            draft = existingOpt.get();
            draft.setContentJson(json);
            draft.setStatus(DraftStatus.DRAFT);
            draft.setCreatedBy(operator);
            draft.setRequestedBy(null);
            draft.setApprovedBy(null);
            draft.setValidationError(null);
            draft.setUpdatedAt(Instant.now());
        } else {
            draft = ConfigurationDraftEntity.builder()
                    .projectKey(projectKey)
                    .envType(envType)
                    .status(DraftStatus.DRAFT)
                    .contentJson(json)
                    .version(1L)
                    .createdBy(operator)
                    .build();
        }

        return draftRepository.save(draft);
    }

    @Transactional
    public ValidationResult validateDraft(String projectKey, EnvironmentType envType) {
        ConfigurationDraftEntity draft = draftRepository.findByProjectKeyAndEnvType(projectKey, envType)
                .orElseThrow(() -> new IllegalArgumentException("Draft not found for " + projectKey + " / " + envType));

        ConfigurationSnapshot snapshot;
        try {
            snapshot = objectMapper.readValue(draft.getContentJson(), ConfigurationSnapshot.class);
        } catch (Exception e) {
            draft.setStatus(DraftStatus.VALIDATION_FAILED);
            draft.setValidationError("JSON Deserialization failed: " + e.getMessage());
            draftRepository.save(draft);
            return new ValidationResult(false, java.util.List.of("JSON Deserialization failed"));
        }

        ValidationResult result = validationService.validate(snapshot, projectKey, envType);
        if (result.valid()) {
            draft.setStatus(DraftStatus.VALIDATED);
            draft.setValidationError(null);
        } else {
            draft.setStatus(DraftStatus.VALIDATION_FAILED);
            draft.setValidationError(String.join(", ", result.errors()));
        }
        draftRepository.save(draft);
        return result;
    }
}
