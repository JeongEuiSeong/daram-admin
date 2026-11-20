package com.daram.admin.sdk.outbox;

import lombok.extern.slf4j.Slf4j;

@Slf4j
public class LoggingOutboxMessageDispatcher implements OutboxMessageDispatcher {

    @Override
    public void dispatch(DaramOutboxEvent event) throws Exception {
        log.info("[Outbox Dispatcher] Dispatching event to destination '{}': Type={}, AggregateId={}, Payload={}",
                event.getDestinationTopic(), event.getEventType(), event.getAggregateId(), event.getPayloadJson());
    }
}
