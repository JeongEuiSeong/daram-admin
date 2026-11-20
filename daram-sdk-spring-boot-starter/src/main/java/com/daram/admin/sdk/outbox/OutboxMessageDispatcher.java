package com.daram.admin.sdk.outbox;

public interface OutboxMessageDispatcher {
    /**
     * 아웃박스 이벤트를 외부 브로커(Kafka, HTTP, Webhook 등)로 실제 발행
     */
    void dispatch(DaramOutboxEvent event) throws Exception;
}
