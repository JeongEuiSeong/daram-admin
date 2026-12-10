package com.daram.admin.management.sdkauth;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class SdkAuthPropertiesTest {

    @EnableConfigurationProperties(SdkAuthProperties.class)
    static class Config {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void defaultsToPermissive() {
        runner.run(ctx -> assertThat(ctx.getBean(SdkAuthProperties.class).getMode()).isEqualTo(SdkAuthMode.PERMISSIVE));
    }

    @Test
    void bindsEnforce() {
        runner.withPropertyValues("daram.sdk-auth.mode=ENFORCE")
                .run(ctx -> assertThat(ctx.getBean(SdkAuthProperties.class).getMode()).isEqualTo(SdkAuthMode.ENFORCE));
    }

    @Test
    void invalidModeFailsStartup() {
        runner.withPropertyValues("daram.sdk-auth.mode=BOGUS").run(ctx -> assertThat(ctx).hasFailed());
    }
}
