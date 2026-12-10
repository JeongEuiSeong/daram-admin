package com.daram.admin.management.sdkauth;

/** 보관(ARCHIVED)된 프로젝트에서 SDK 클라이언트 등록/키 교체를 시도했을 때. 컨트롤러가 409 PROJECT_ARCHIVED 로 매핑한다. */
public class SdkProjectArchivedException extends RuntimeException {
    public SdkProjectArchivedException(String projectKey) {
        super("보관된 프로젝트는 변경할 수 없습니다: " + projectKey);
    }
}
