package com.daram.admin.management.security.project;

import com.daram.admin.management.repository.ApiCallRecordRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;

/** {recordId} URI 변수로 api_call_records.project_key를 조회한다. */
@Component
@RequiredArgsConstructor
public class ApiCallRecordProjectKeyResolver implements ProjectKeyResolver {

    private final ApiCallRecordRepository apiCallRecordRepository;

    @Override
    public Optional<String> resolve(Map<String, String> uriVariables) {
        String raw = uriVariables.get("recordId");
        if (raw == null) {
            return Optional.empty();
        }
        try {
            return apiCallRecordRepository.findById(Long.valueOf(raw))
                    .map(r -> r.getProjectKey());
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
