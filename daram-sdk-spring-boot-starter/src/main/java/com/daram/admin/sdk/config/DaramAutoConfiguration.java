package com.daram.admin.sdk.config;

import com.daram.admin.sdk.auth.DaramAuthProvider;
import com.daram.admin.sdk.auth.SdkSecretResolver;
import com.daram.admin.sdk.batch.DaramBatchClient;
import com.daram.admin.sdk.batch.DaramBatchCoordinator;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.daram.admin.sdk.client.PartnerApiClient;
import com.daram.admin.sdk.flag.FeatureFlagClient;
import com.daram.admin.sdk.idempotency.IdempotencyStore;
import com.daram.admin.sdk.idempotency.IdempotentAspect;
import com.daram.admin.sdk.idempotency.MemoryIdempotencyStore;
import com.daram.admin.sdk.outbox.DaramOutboxPublisher;
import com.daram.admin.sdk.outbox.DaramOutboxStore;
import com.daram.admin.sdk.outbox.JdbcOutboxStore;
import com.daram.admin.sdk.outbox.KafkaOutboxMessageDispatcher;
import com.daram.admin.sdk.outbox.LoggingOutboxMessageDispatcher;
import com.daram.admin.sdk.outbox.MemoryOutboxStore;
import com.daram.admin.sdk.outbox.OutboxMessageDispatcher;
import com.daram.admin.sdk.outbox.OutboxRelayScheduler;
import org.springframework.jdbc.core.JdbcTemplate;
import com.daram.admin.sdk.saga.MemorySagaStateStore;
import com.daram.admin.sdk.saga.SagaCoordinator;
import com.daram.admin.sdk.saga.SagaStateStore;
import com.daram.admin.sdk.policy.DaramPolicyCatalog;
import com.daram.admin.sdk.policy.PolicyReconciler;
import com.daram.admin.sdk.policy.SystemPolicyClient;
import com.daram.admin.sdk.resilience.DaramResilienceExecutor;
import com.daram.admin.sdk.sync.ConfigurationSyncClient;
import com.daram.admin.sdk.telemetry.HttpTelemetryPublisher;
import com.daram.admin.sdk.telemetry.KafkaTelemetryPublisher;
import com.daram.admin.sdk.telemetry.TelemetryClient;
import com.daram.admin.sdk.telemetry.TelemetryPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.daram.admin.sdk.config.boundary.ConfigBoundaryVerifier;
import java.util.Map;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@AutoConfiguration
@EnableScheduling
@EnableConfigurationProperties(DaramSdkProperties.class)
@ConditionalOnProperty(prefix = "daram.sdk", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DaramAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ObjectMapper daramObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.findAndRegisterModules();
        return mapper;
    }

    /**
     * 설정 경계 검사. 빈 초기화 시 {@code enforce()} 1회 — STRICT 위반이면 기동 실패.
     * 전역 lazy-initialization 에서도 기동 시 실행되도록 {@code @Lazy(false)}.
     */
    @Bean
    @Lazy(false)
    @ConditionalOnMissingBean
    public ConfigBoundaryVerifier daramConfigBoundaryVerifier(ConfigurableEnvironment environment,
                                                              DaramSdkProperties properties) {
        return new EnforcingConfigBoundaryVerifier(environment, properties, System.getenv());
    }

    static class EnforcingConfigBoundaryVerifier extends ConfigBoundaryVerifier implements InitializingBean {
        EnforcingConfigBoundaryVerifier(ConfigurableEnvironment env, DaramSdkProperties props, Map<String, String> systemEnv) {
            super(env, props, systemEnv);
        }

        @Override
        public void afterPropertiesSet() {
            enforce();
        }
    }

    @Bean
    @ConditionalOnMissingBean
    public LocalSnapshotStore localSnapshotStore(DaramSdkProperties properties, ObjectMapper daramObjectMapper) {
        return new LocalSnapshotStore(properties, daramObjectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public DaramRestClientFactory daramRestClientFactory() {
        return new DaramRestClientFactory();
    }

    @Bean
    @ConditionalOnMissingBean
    public SdkSecretResolver sdkSecretResolver(DaramSdkProperties properties, DaramRestClientFactory daramRestClientFactory) {
        return new SdkSecretResolver(properties, daramRestClientFactory);
    }

    @Bean
    @ConditionalOnMissingBean
    public DaramAuthProvider daramAuthProvider() {
        return new DaramAuthProvider();
    }

    @Bean
    @ConditionalOnMissingBean
    public DaramResilienceExecutor daramResilienceExecutor() {
        return new DaramResilienceExecutor();
    }

    @Bean
    @ConditionalOnMissingBean
    public FeatureFlagClient featureFlagClient(LocalSnapshotStore localSnapshotStore) {
        return new FeatureFlagClient(localSnapshotStore);
    }

    @Bean
    @ConditionalOnMissingBean
    public SystemPolicyClient systemPolicyClient(LocalSnapshotStore localSnapshotStore, ObjectMapper daramObjectMapper,
                                                 ObjectProvider<DaramPolicyCatalog> catalogs) {
        return new SystemPolicyClient(localSnapshotStore, daramObjectMapper, catalogs.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean
    public PolicyReconciler policyReconciler(SystemPolicyClient systemPolicyClient,
                                             ConfigBoundaryVerifier configBoundaryVerifier,
                                             LocalSnapshotStore localSnapshotStore) {
        PolicyReconciler reconciler = new PolicyReconciler(systemPolicyClient, configBoundaryVerifier, localSnapshotStore);
        localSnapshotStore.addUpdateListener(reconciler::onSnapshotUpdated);
        return reconciler;
    }

    @Bean
    @ConditionalOnMissingBean(TelemetryPublisher.class)
    @ConditionalOnProperty(name = "daram.sdk.telemetry-channel", havingValue = "http", matchIfMissing = true)
    public TelemetryPublisher httpTelemetryPublisher(DaramSdkProperties properties, DaramRestClientFactory daramRestClientFactory) {
        return new HttpTelemetryPublisher(properties, daramRestClientFactory);
    }

    @Bean
    @ConditionalOnMissingBean
    public TelemetryClient telemetryClient(TelemetryPublisher publisher, DaramSdkProperties properties) {
        return new TelemetryClient(publisher, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public ConfigurationSyncClient configurationSyncClient(
            LocalSnapshotStore localSnapshotStore, DaramSdkProperties properties, DaramRestClientFactory daramRestClientFactory,
            ObjectProvider<SystemPolicyClient> systemPolicyClient) {
        return new ConfigurationSyncClient(localSnapshotStore, properties, daramRestClientFactory,
                systemPolicyClient.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public IdempotencyStore idempotencyStore(ObjectMapper daramObjectMapper) {
        return new MemoryIdempotencyStore(daramObjectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public IdempotentAspect idempotentAspect(IdempotencyStore idempotencyStore, ObjectMapper daramObjectMapper) {
        return new IdempotentAspect(idempotencyStore, daramObjectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public DaramOutboxStore daramOutboxStore(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        JdbcTemplate jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
        if (jdbcTemplate != null) {
            return new JdbcOutboxStore(jdbcTemplate);
        }
        return new MemoryOutboxStore();
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @org.springframework.boot.autoconfigure.condition.ConditionalOnClass(name = "org.springframework.kafka.core.KafkaTemplate")
    static class KafkaConfiguration {

        @Bean
        @ConditionalOnMissingBean(TelemetryPublisher.class)
        @ConditionalOnProperty(name = "daram.sdk.telemetry-channel", havingValue = "kafka")
        public TelemetryPublisher kafkaTelemetryPublisher(
                DaramSdkProperties properties,
                ObjectProvider<KafkaTemplate<String, Object>> kafkaTemplateProvider,
                ObjectMapper daramObjectMapper) {
            return new KafkaTelemetryPublisher(properties, kafkaTemplateProvider, daramObjectMapper);
        }

        @Bean
        @org.springframework.boot.autoconfigure.condition.ConditionalOnBean(KafkaTemplate.class)
        @ConditionalOnMissingBean(OutboxMessageDispatcher.class)
        @SuppressWarnings("unchecked")
        public OutboxMessageDispatcher kafkaOutboxMessageDispatcher(KafkaTemplate<?, ?> kafkaTemplate) {
            return new KafkaOutboxMessageDispatcher((KafkaTemplate<String, Object>) kafkaTemplate);
        }
    }

    @Bean
    @ConditionalOnMissingBean(OutboxMessageDispatcher.class)
    public OutboxMessageDispatcher loggingOutboxMessageDispatcher() {
        return new LoggingOutboxMessageDispatcher();
    }

    @Bean
    @ConditionalOnMissingBean
    public DaramOutboxPublisher daramOutboxPublisher(
            DaramOutboxStore daramOutboxStore,
            OutboxMessageDispatcher outboxMessageDispatcher,
            ObjectMapper daramObjectMapper) {
        return new DaramOutboxPublisher(daramOutboxStore, outboxMessageDispatcher, daramObjectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public OutboxRelayScheduler outboxRelayScheduler(
            DaramOutboxStore daramOutboxStore,
            OutboxMessageDispatcher outboxMessageDispatcher) {
        return new OutboxRelayScheduler(daramOutboxStore, outboxMessageDispatcher);
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaStateStore sagaStateStore() {
        return new MemorySagaStateStore();
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaCoordinator sagaCoordinator(SagaStateStore sagaStateStore) {
        return new SagaCoordinator(sagaStateStore);
    }

    @Bean
    @ConditionalOnMissingBean
    public PartnerApiClient partnerApiClient(
            LocalSnapshotStore localSnapshotStore,
            DaramResilienceExecutor daramResilienceExecutor,
            DaramAuthProvider daramAuthProvider,
            SdkSecretResolver sdkSecretResolver,
            TelemetryClient telemetryClient,
            ObjectMapper daramObjectMapper) {
        return new PartnerApiClient(
                localSnapshotStore, daramResilienceExecutor, daramAuthProvider, sdkSecretResolver, telemetryClient, daramObjectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "daram.sdk.batch", name = "enabled", havingValue = "true", matchIfMissing = true)
    public DaramBatchClient daramBatchClient(DaramSdkProperties properties, DaramRestClientFactory daramRestClientFactory) {
        return new DaramBatchClient(properties, daramRestClientFactory);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "daram.sdk.batch", name = "enabled", havingValue = "true", matchIfMissing = true)
    public DaramBatchCoordinator daramBatchCoordinator(
            DaramBatchClient daramBatchClient,
            DaramSdkProperties properties,
            ObjectMapper daramObjectMapper,
            ObjectProvider<ConfigurationSyncClient> syncClientProvider) {
        return new DaramBatchCoordinator(
                daramBatchClient, properties, daramObjectMapper, syncClientProvider.getIfAvailable());
    }
}
