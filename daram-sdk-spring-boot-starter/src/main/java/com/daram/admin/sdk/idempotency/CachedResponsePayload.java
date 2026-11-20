package com.daram.admin.sdk.idempotency;

public class CachedResponsePayload {
    private boolean responseEntity;
    private int statusCode = 200;
    private String bodyJson;

    public CachedResponsePayload() {
    }

    public CachedResponsePayload(boolean responseEntity, int statusCode, String bodyJson) {
        this.responseEntity = responseEntity;
        this.statusCode = statusCode;
        this.bodyJson = bodyJson;
    }

    public boolean isResponseEntity() {
        return responseEntity;
    }

    public void setResponseEntity(boolean responseEntity) {
        this.responseEntity = responseEntity;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public void setStatusCode(int statusCode) {
        this.statusCode = statusCode;
    }

    public String getBodyJson() {
        return bodyJson;
    }

    public void setBodyJson(String bodyJson) {
        this.bodyJson = bodyJson;
    }
}
