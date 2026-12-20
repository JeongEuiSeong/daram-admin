package com.daram.admin.management.service;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.util.MaskingUtil;
import com.daram.admin.management.domain.BatchJobEntity;
import com.daram.admin.management.domain.BatchJobExecutionEntity;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.dto.McpReportDto;
import com.daram.admin.management.mcpkey.McpKeyRepository;
import com.daram.admin.management.repository.BatchJobExecutionRepository;
import com.daram.admin.management.repository.BatchJobRepository;
import com.daram.admin.management.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * MCP 키로 읽는 배치 보고서. 프로젝트 접근 검사는 호출자(컨트롤러)가 끝낸 뒤에 부른다.
 * 집계는 Java 에서 한다(기간 최대 7일, 잡당 수백 건 규모).
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class McpReportService {

    static final int ERROR_MAX_LEN = 500;
    private static final String MASK = "********";

    /**
     * MaskingUtil 은 JSON 필드와 일부 서식(이메일, Bearer 등)만 가리고 자유 문장의 `password=값` 은 가리지 않는다.
     * 키워드가 이름에 들어간 `이름=값`, `이름: 값` (값은 따옴표 문자열이거나 공백 전까지)을 추가로 가린다.
     * 공백이 든 따옴표 없는 비밀번호는 첫 단어만 가려진다.
     */
    private static final Pattern KEY_VALUE_SECRET = Pattern.compile(
            "(?i)([\\w.-]*(?:password|passwd|pwd|secret|token|api[_-]?key|credential|authorization|cvv|cvc)[\\w.-]*"
                    + "\\s*[=:]\\s*)(\"[^\"]*\"|'[^']*'|\\S+)");

    private final ProjectRepository projectRepository;
    private final BatchJobRepository jobRepository;
    private final BatchJobExecutionRepository executionRepository;
    private final McpKeyRepository keyRepository;
    private final Clock clock;

    public McpReportDto.ProjectsResponse projects(Long keyId, Set<String> accessibleKeys) {
        Instant now = clock.instant();
        McpReportDto.KeyInfo keyInfo = keyRepository.findById(keyId)
                .map(k -> new McpReportDto.KeyInfo(k.getKeyPrefix(), k.getExpiresAt(),
                        Math.max(0, Duration.between(now, k.getExpiresAt()).toDays())))
                .orElse(new McpReportDto.KeyInfo(null, null, 0));

        Map<String, TreeSet<EnvironmentType>> envs = new HashMap<>();
        if (!accessibleKeys.isEmpty()) {
            for (Object[] row : jobRepository.findRegisteredEnvs(accessibleKeys)) {
                envs.computeIfAbsent((String) row[0], k -> new TreeSet<>()).add((EnvironmentType) row[1]);
            }
        }
        List<McpReportDto.ProjectItem> items = projectRepository.findByProjectKeyIn(accessibleKeys).stream()
                .filter(p -> p.getStatus() == ProjectStatus.ACTIVE)
                .sorted(Comparator.comparing(ProjectEntity::getProjectKey))
                .map(p -> new McpReportDto.ProjectItem(p.getProjectKey(), p.getName(),
                        List.copyOf(envs.getOrDefault(p.getProjectKey(), new TreeSet<>()))))
                .toList();
        return new McpReportDto.ProjectsResponse(keyInfo, items);
    }

    /**
     * runs/completed/failed/소요 시간/lastError 는 시작 시각이 [from, to) 인 실행, running 계열은 기간과 무관한 모든 RUNNING 실행,
     * last* 는 잡의 가장 최근 실행에서 온다. 소요 시간은 끝난 실행(종료 시각이 있고 건너뛴 것이 아닌 실행)만 쓴다.
     */
    public McpReportDto.SummaryResponse summary(String projectKey, EnvironmentType env, Instant from, Instant to) {
        Instant now = clock.instant();
        List<BatchJobEntity> jobs = jobRepository.findByProjectKeyAndEnvTypeOrderByJobKeyAsc(projectKey, env);

        Map<String, List<BatchJobExecutionEntity>> inWindow = new HashMap<>();
        for (BatchJobExecutionEntity e : executionRepository
                .findByProjectKeyAndEnvTypeAndStartedAtGreaterThanEqualAndStartedAtLessThan(projectKey, env, from, to)) {
            inWindow.computeIfAbsent(e.getJobKey(), k -> new ArrayList<>()).add(e);
        }
        Map<String, List<BatchJobExecutionEntity>> running = new HashMap<>();
        for (BatchJobExecutionEntity e : executionRepository
                .findByProjectKeyAndEnvTypeAndStatus(projectKey, env, BatchExecutionStatus.RUNNING)) {
            running.computeIfAbsent(e.getJobKey(), k -> new ArrayList<>()).add(e);
        }
        Map<String, BatchJobExecutionEntity> latest = new HashMap<>();
        for (BatchJobExecutionEntity e : executionRepository.findLatestPerJob(projectKey, env)) {
            latest.merge(e.getJobKey(), e, (a, b) -> a.getId() >= b.getId() ? a : b);
        }

        List<McpReportDto.JobSummary> result = new ArrayList<>();
        for (BatchJobEntity job : jobs) {
            result.add(summarize(job, inWindow.getOrDefault(job.getJobKey(), List.of()),
                    running.getOrDefault(job.getJobKey(), List.of()), latest.get(job.getJobKey()), now));
        }
        return new McpReportDto.SummaryResponse(projectKey, env, from, to, result);
    }

    private McpReportDto.JobSummary summarize(BatchJobEntity job, List<BatchJobExecutionEntity> windowRuns,
                                              List<BatchJobExecutionEntity> runningRuns,
                                              BatchJobExecutionEntity last, Instant now) {
        EnumMap<BatchExecutionStatus, Long> counts = new EnumMap<>(BatchExecutionStatus.class);
        windowRuns.forEach(e -> counts.merge(e.getStatus(), 1L, Long::sum));

        List<Long> durations = windowRuns.stream()
                .filter(e -> e.getFinishedAt() != null && isRealRun(e.getStatus()))
                .map(e -> Math.max(0, Duration.between(e.getStartedAt(), e.getFinishedAt()).getSeconds()))
                .sorted().toList();

        String lastError = windowRuns.stream()
                .filter(e -> e.getStatus() == BatchExecutionStatus.FAILED
                        && e.getErrorMessage() != null && !e.getErrorMessage().isBlank())
                .max(Comparator.comparing(BatchJobExecutionEntity::getStartedAt)
                        .thenComparing(BatchJobExecutionEntity::getId))
                .map(e -> sanitizeError(e.getErrorMessage())).orElse(null);

        Optional<BatchJobExecutionEntity> oldestRunning = runningRuns.stream()
                .min(Comparator.comparing(BatchJobExecutionEntity::getStartedAt));

        return new McpReportDto.JobSummary(job.getJobKey(), job.getJobName(), job.getCronExpression(),
                windowRuns.size(), counts.getOrDefault(BatchExecutionStatus.COMPLETED, 0L),
                counts.getOrDefault(BatchExecutionStatus.FAILED, 0L), runningRuns.size(),
                last == null ? null : last.getStatus(),
                last == null ? null : last.getStartedAt(),
                last == null ? null : last.getFinishedAt(),
                lastError, median(durations), durations.isEmpty() ? null : durations.get(durations.size() - 1),
                job.getLastWorkerSeenAt(),
                oldestRunning.map(e -> Math.max(0, Duration.between(e.getStartedAt(), now).getSeconds())).orElse(null),
                oldestRunning.map(BatchJobExecutionEntity::getLastHeartbeatAt).orElse(null));
    }

    private static boolean isRealRun(BatchExecutionStatus s) {
        return s != BatchExecutionStatus.SKIPPED_KILL_SWITCH && s != BatchExecutionStatus.SKIPPED_LOCKED;
    }

    private static Double median(List<Long> sorted) {
        if (sorted.isEmpty()) {
            return null;
        }
        int n = sorted.size();
        return n % 2 == 1 ? (double) sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }

    /** 최신순. limit+1건을 읽어 더 있는지(truncated)만 알려준다. */
    public McpReportDto.ExecutionsResponse executions(String projectKey, EnvironmentType env,
                                                      BatchExecutionStatus status, String jobKey,
                                                      Instant from, Instant to, int limit) {
        Specification<BatchJobExecutionEntity> spec = (root, q, cb) -> cb.and(
                cb.equal(root.get("projectKey"), projectKey),
                cb.equal(root.get("envType"), env),
                cb.greaterThanOrEqualTo(root.get("startedAt"), from),
                cb.lessThan(root.get("startedAt"), to));
        if (status != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("status"), status));
        }
        if (jobKey != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("jobKey"), jobKey));
        }
        List<BatchJobExecutionEntity> rows = executionRepository.findAll(spec,
                PageRequest.of(0, limit + 1, Sort.by(Sort.Order.desc("startedAt"), Sort.Order.desc("id")))).getContent();
        boolean truncated = rows.size() > limit;
        List<McpReportDto.ExecutionItem> items = rows.stream().limit(limit)
                .map(e -> new McpReportDto.ExecutionItem(e.getExecutionId(), e.getJobKey(), e.getStatus(),
                        e.getTriggerType(), e.getTriggeredBy(), e.getStartedAt(), e.getFinishedAt(),
                        sanitizeError(e.getErrorMessage())))
                .toList();
        return new McpReportDto.ExecutionsResponse(items, truncated);
    }

    /** 먼저 가리고 그다음 500자로 자른다(자르는 지점에 비밀 조각이 남지 않게). */
    static String sanitizeError(String raw) {
        if (raw == null) {
            return null;
        }
        String masked = MaskingUtil.maskAll(raw);
        masked = KEY_VALUE_SECRET.matcher(masked).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(m.group(1) + MASK));
        if (masked.length() <= ERROR_MAX_LEN) {
            return masked;
        }
        int end = ERROR_MAX_LEN;
        if (Character.isHighSurrogate(masked.charAt(end - 1))) {
            end--;
        }
        return masked.substring(0, end);
    }
}
