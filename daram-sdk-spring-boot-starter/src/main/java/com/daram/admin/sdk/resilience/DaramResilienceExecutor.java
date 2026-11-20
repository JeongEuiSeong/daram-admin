package com.daram.admin.sdk.resilience;

import com.daram.admin.common.model.ResilienceConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

@Component
@Slf4j
public class DaramResilienceExecutor {

    private final Map<String, CircuitBreaker> circuitBreakers = new ConcurrentHashMap<>();
    private final Map<String, Retry> retries = new ConcurrentHashMap<>();
    private final Map<String, RateLimiter> rateLimiters = new ConcurrentHashMap<>();

    private static final Set<String> MUTATION_METHODS = Set.of("POST", "PATCH", "DELETE");

    public <T> T execute(
            String apiId,
            String httpMethod,
            boolean isIdempotent,
            ResilienceConfig config,
            Supplier<T> action) {

        if (config == null) {
            config = new ResilienceConfig();
        }

        // 1. Rate Limiter
        RateLimiter rateLimiter = getOrCreateRateLimiter(apiId, config);

        // 2. Circuit Breaker
        CircuitBreaker circuitBreaker = getOrCreateCircuitBreaker(apiId, config);

        // 3. Retry (멱등성이 없는데 mutation method면 재시도 1회로 제한)
        boolean allowRetry = isIdempotent || !MUTATION_METHODS.contains(httpMethod.toUpperCase());
        int maxAttempts = allowRetry ? (config.getMaxRetryAttempts() != null ? config.getMaxRetryAttempts() : 1) : 1;
        Retry retry = getOrCreateRetry(apiId, config, maxAttempts);

        Supplier<T> decorated = RateLimiter.decorateSupplier(rateLimiter, action);
        if (config.getCircuitBreakerEnabled() != null && config.getCircuitBreakerEnabled()) {
            decorated = CircuitBreaker.decorateSupplier(circuitBreaker, decorated);
        }
        decorated = Retry.decorateSupplier(retry, decorated);

        return decorated.get();
    }

    private CircuitBreaker getOrCreateCircuitBreaker(String apiId, ResilienceConfig config) {
        return circuitBreakers.computeIfAbsent(apiId, id -> {
            CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                    .failureRateThreshold(config.getFailureRateThreshold() != null ? config.getFailureRateThreshold() : 50.0f)
                    .minimumNumberOfCalls(config.getMinimumNumberOfCalls() != null ? config.getMinimumNumberOfCalls() : 10)
                    .waitDurationInOpenState(Duration.ofMillis(config.getWaitDurationInOpenStateMs() != null ? config.getWaitDurationInOpenStateMs() : 10000L))
                    .build();
            return CircuitBreaker.of(apiId, cbConfig);
        });
    }

    private Retry getOrCreateRetry(String apiId, ResilienceConfig config, int maxAttempts) {
        String retryKey = apiId + ":" + maxAttempts;
        return retries.computeIfAbsent(retryKey, k -> {
            long initial = config.getInitialBackoffMs() != null ? config.getInitialBackoffMs() : 500L;
            double mult = config.getBackoffMultiplier() != null ? config.getBackoffMultiplier() : 2.0;
            IntervalFunction intervalFn = IntervalFunction.ofExponentialRandomBackoff(initial, mult);

            RetryConfig retryConfig = RetryConfig.custom()
                    .maxAttempts(maxAttempts)
                    .intervalFunction(intervalFn)
                    .retryExceptions(Exception.class)
                    .build();
            return Retry.of(apiId, retryConfig);
        });
    }

    private RateLimiter getOrCreateRateLimiter(String apiId, ResilienceConfig config) {
        return rateLimiters.computeIfAbsent(apiId, id -> {
            int rps = config.getRateLimitRps() != null ? config.getRateLimitRps() : 100;
            RateLimiterConfig rlConfig = RateLimiterConfig.custom()
                    .limitForPeriod(rps)
                    .limitRefreshPeriod(Duration.ofSeconds(1))
                    .timeoutDuration(Duration.ofMillis(500))
                    .build();
            return RateLimiter.of(apiId, rlConfig);
        });
    }
}
