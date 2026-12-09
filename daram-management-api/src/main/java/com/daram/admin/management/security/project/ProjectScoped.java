package com.daram.admin.management.security.project;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 프로젝트 스코프 엔드포인트 표시. resolver가 URI 변수로부터 projectKey를 결정한다. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ProjectScoped {
    Class<? extends ProjectKeyResolver> resolver();
}
