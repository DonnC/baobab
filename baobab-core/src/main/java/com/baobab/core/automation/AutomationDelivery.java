package com.baobab.core.automation;

import java.util.Map;

/** An app-owned at-least-once destination. The recipient must deduplicate deliveryId. */
public interface AutomationDelivery {
    String destination();
    void deliver(String deliveryId, Map<String, Object> payload) throws Exception;
}
