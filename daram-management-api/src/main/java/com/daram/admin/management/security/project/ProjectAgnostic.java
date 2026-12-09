package com.daram.admin.management.security.project;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 프로젝트와 무관한 엔드포인트(프로젝트 스코프 검사 대상 아님) 표시. */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface ProjectAgnostic {
}
