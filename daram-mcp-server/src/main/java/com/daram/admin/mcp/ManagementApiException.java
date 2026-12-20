package com.daram.admin.mcp;

/** 관리 서버 호출 실패. 메시지는 모델과 사용자에게 그대로 보여도 되는 문장이며, 원인 예외는 담지 않는다. */
public class ManagementApiException extends RuntimeException {

    public ManagementApiException(String userMessage) {
        super(userMessage);
    }

    public String getUserMessage() {
        return getMessage();
    }
}
