package com.daram.admin.management.security.project;

import java.util.Map;
import java.util.Optional;

/** URI 변수로부터 projectKey를 결정한다. 스프링 빈으로 등록되어야 한다. */
public interface ProjectKeyResolver {
    Optional<String> resolve(Map<String, String> uriVariables);
}
