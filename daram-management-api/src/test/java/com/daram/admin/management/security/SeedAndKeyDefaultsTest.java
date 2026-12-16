package com.daram.admin.management.security;

import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.secret.DbEnvelopeSecretProvider;
import com.daram.admin.management.service.DraftService;
import com.daram.admin.management.service.PublishService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 공개 저장소에 있는 샘플 계정과 개발용 키가 로컬 밖에서 쓰이지 않는지 확인한다. */
class SeedAndKeyDefaultsTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(ProjectRepository.class, () -> mock(ProjectRepository.class))
            .withBean(UserRepository.class, () -> mock(UserRepository.class))
            .withBean(ProjectMemberRepository.class, () -> mock(ProjectMemberRepository.class))
            .withBean(DbEnvelopeSecretProvider.class, () -> mock(DbEnvelopeSecretProvider.class))
            .withBean(DraftService.class, () -> mock(DraftService.class))
            .withBean(PublishService.class, () -> mock(PublishService.class))
            .withBean(PasswordEncoder.class, () -> mock(PasswordEncoder.class))
            .withUserConfiguration(DataInitializer.class);

    @Test
    @DisplayName("샘플 데이터는 설정하지 않으면 만들지 않는다")
    void seedIsOffByDefault() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(DataInitializer.class));
    }

    @Test
    @DisplayName("샘플 데이터는 daram.seed.enabled=true 일 때만 만든다")
    void seedRunsOnlyWhenEnabled() {
        runner.withPropertyValues("daram.seed.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(DataInitializer.class));
    }

    @Test
    @DisplayName("기본 설정과 k8s 설정에는 마스터키·JWT 키·샘플 데이터 설정이 없다")
    void sharedConfigHasNoKeysOrSeed() throws IOException {
        for (String file : List.of("application.yml", "application-k8s.yml")) {
            assertThat(property(file, "daram.secret.master-key")).as(file).isNull();
            assertThat(property(file, "daram.security.jwt-secret")).as(file).isNull();
            assertThat(property(file, "daram.seed.enabled")).as(file).isNull();
        }
    }

    @Test
    @DisplayName("local 프로필에는 개발용 마스터키와 샘플 데이터 설정이 있다")
    void localProfileKeepsDevDefaults() throws IOException {
        assertThat(property("application-local.yml", "daram.secret.master-key")).isNotNull();
        assertThat(property("application-local.yml", "daram.seed.enabled")).isEqualTo(true);
    }

    /** 테스트 클래스패스의 application.yml 이 아니라 실제 배포되는 파일을 읽는다. */
    private static Object property(String file, String key) throws IOException {
        FileSystemResource resource = new FileSystemResource("src/main/resources/" + file);
        assertThat(resource.exists()).as(file).isTrue();
        for (PropertySource<?> source : new YamlPropertySourceLoader().load(file, resource)) {
            if (source.containsProperty(key)) {
                return source.getProperty(key);
            }
        }
        return null;
    }
}
