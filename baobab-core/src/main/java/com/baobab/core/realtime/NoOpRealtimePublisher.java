package com.baobab.core.realtime;

public class NoOpRealtimePublisher implements RealtimePublisher {

    @Override
    public void publishToUser(String userId, String destination, RealtimeMessage message) {
    }

    @Override
    public void publishToTenant(String tenantId, String destination, RealtimeMessage message) {
    }
}
