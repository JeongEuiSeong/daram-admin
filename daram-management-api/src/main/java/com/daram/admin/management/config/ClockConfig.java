package com.daram.admin.management.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** 시간 의존 정책(예: 영구 삭제 7일 규칙)을 테스트에서 제어할 수 있도록 Clock 을 주입 가능하게 노출한다. */
@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
