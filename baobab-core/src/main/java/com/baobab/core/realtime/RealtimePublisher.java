package com.baobab.core.realtime;

public interface RealtimePublisher {

    void publishToUser(String userId, String destination, RealtimeMessage message);

    void publishToTenant(String tenantId, String destination, RealtimeMessage message);
}
