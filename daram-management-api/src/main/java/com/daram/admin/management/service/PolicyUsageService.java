package com.daram.admin.management.service;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.management.domain.ConfigurationSnapshotEntity;
import com.daram.admin.management.domain.RuntimeInstanceEntity;
import com.daram.admin.management.dto.PolicyUsageDto;
import com.daram.admin.management.repository.ConfigurationSnapshotRepository;
import com.daram.admin.management.repository.RuntimeInstanceRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 살아있는 SDK 인스턴스가 보고한 선언/폴백 정책 키를 클라이언트 단위로 집계하고,
 * 최신 스냅샷에 없는 키(missing)를 계산한다. 정책 값은 읽지도 반환하지도 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PolicyUsageService {

    static final Duration LIVE_WINDOW = Duration.ofMinutes(5);
    static final String UNNAMED_CLIENT = "(이름 없음)";

    private final RuntimeInstanceRepository instanceRepository;
    private final ConfigurationSnapshotRepository snapshotRepository;
    private final PolicyKeyListCodec codec;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public PolicyUsageDto.Response usage(String projectKey, EnvironmentType envType, Instant now) {
        Optional<ConfigurationSnapshotEntity> snapshot =
                snapshotRepository.findTopByProjectKeyAndEnvTypeOrderByVersionDesc(projectKey, envType);
        // null = 스냅샷 없음(전부 missing), 비어있어도 파싱 성공이면 그 키 집합, 파싱 실패면 missing 계산 생략
        Optional<java.util.Set<String>> snapshotKeys = snapshot.flatMap(s -> policyKeys(s, projectKey, envType));
        boolean parseFailed = snapshot.isPresent() && snapshotKeys.isEmpty();

        Map<String, List<RuntimeInstanceEntity>> byClient = new TreeMap<>();
        for (RuntimeInstanceEntity i : instanceRepository
                .findByProjectKeyAndEnvTypeAndLastHeartbeatAtAfter(projectKey, envType, now.minus(LIVE_WINDOW))) {
            String name = i.getClientName() == null ? UNNAMED_CLIENT : i.getClientName();
            byClient.computeIfAbsent(name, k -> new ArrayList<>()).add(i);
        }

        List<PolicyUsageDto.ClientUsage> clients = new ArrayList<>();
        byClient.forEach((name, instances) -> {
            TreeSet<String> declared = new TreeSet<>();
            TreeSet<String> fallback = new TreeSet<>();
            int reporting = 0;
            Instant last = null;
            for (RuntimeInstanceEntity i : instances) {
                List<String> d = codec.decode(i.getDeclaredPolicyKeysJson());
                if (d != null) {
                    reporting++;
                    declared.addAll(d);
                    List<String> f = codec.decode(i.getFallbackPolicyKeysJson());
                    if (f != null) {
                        fallback.addAll(f);
                    }
                }
                if (last == null || i.getLastHeartbeatAt().isAfter(last)) {
                    last = i.getLastHeartbeatAt();
                }
            }
            List<String> missing = parseFailed ? List.of()
                    : declared.stream().filter(k -> snapshotKeys.map(s -> !s.contains(k)).orElse(true)).toList();
            clients.add(new PolicyUsageDto.ClientUsage(name, instances.size(), reporting,
                    List.copyOf(declared), missing, List.copyOf(fallback), last));
        });
        clients.sort(Comparator.comparing(PolicyUsageDto.ClientUsage::clientName));

        return new PolicyUsageDto.Response(envType, snapshot.map(ConfigurationSnapshotEntity::getVersion).orElse(null),
                clients);
    }

    private Optional<java.util.Set<String>> policyKeys(ConfigurationSnapshotEntity entity, String projectKey,
                                                       EnvironmentType envType) {
        try {
            ConfigurationSnapshot parsed = objectMapper.readValue(entity.getContentJson(), ConfigurationSnapshot.class);
            java.util.Set<String> keys = new java.util.HashSet<>();
            if (parsed.getSystemPolicies() != null) {
                parsed.getSystemPolicies().forEach(p -> keys.add(p.getPolicyKey()));
            }
            return Optional.of(keys);
        } catch (Exception e) {
            log.warn("정책 사용 현황: 스냅샷 파싱 실패 project={} env={} version={} ({})", projectKey, envType,
                    entity.getVersion(), e.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
