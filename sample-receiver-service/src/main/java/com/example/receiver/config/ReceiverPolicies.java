package com.example.receiver.config;

import com.daram.admin.sdk.policy.DaramPolicy;
import com.daram.admin.sdk.policy.DaramPolicyCatalog;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** sample-receiver가 읽는 시스템 정책 선언. 키와 코드 폴백을 한 곳에서 관리한다. */
@Configuration
public class ReceiverPolicies {

    public static final DaramPolicy<Integer> RATE_LIMIT_TPS = DaramPolicy.ofInt("rate_limit_tps", 100);
    public static final DaramPolicy<Boolean> MAINTENANCE_MODE = DaramPolicy.ofBoolean("maintenance_mode", false);

    @Bean
    public DaramPolicyCatalog receiverPolicyCatalog() {
        return DaramPolicyCatalog.of(RATE_LIMIT_TPS, MAINTENANCE_MODE);
    }
}
