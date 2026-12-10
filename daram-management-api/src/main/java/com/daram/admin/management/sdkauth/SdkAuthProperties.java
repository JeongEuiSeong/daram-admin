package com.daram.admin.management.sdkauth;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** daram.sdk-auth.* 설정. 잘못된 mode 값은 enum 바인딩 실패로 기동이 중단된다. */
@Getter
@Setter
@ConfigurationProperties("daram.sdk-auth")
public class SdkAuthProperties {
    private SdkAuthMode mode = SdkAuthMode.PERMISSIVE;
}
