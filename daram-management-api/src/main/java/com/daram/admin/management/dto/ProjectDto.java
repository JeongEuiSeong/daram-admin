package com.daram.admin.management.dto;

import com.daram.admin.management.domain.ProjectStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 프로젝트 관리(최고관리자) API DTO. */
public final class ProjectDto {

    private ProjectDto() {
    }

    public record CreateProjectRequest(String projectKey, String name, String description,
                                       Long initialOperatorUserId /* nullable */) {
    }

    public record UpdateProjectRequest(String name, String description) {
    }

    public record ProjectSummary(String projectKey, String name, String description, ProjectStatus status,
                                 Instant createdAt, Instant archivedAt, String archivedBy, long memberCount,
                                 Instant permanentDeleteAvailableAt /* archivedAt + 7d, nullable */) {
    }

    /** code: ARCHIVED_7_DAYS | NO_ACTIVE_INSTANCES | NO_RUNNING_BATCH */
    public record Precondition(String code, boolean passed, String message) {
    }

    public record DeletionPreview(String projectKey, boolean deletable, List<Precondition> preconditions,
                                  Map<String, Long> rowCounts) {
    }

    public record DeleteProjectRequest(String confirmProjectKey, String otpCode) {
    }
}
