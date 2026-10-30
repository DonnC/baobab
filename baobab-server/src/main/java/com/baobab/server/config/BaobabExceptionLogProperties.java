package com.baobab.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** How often the cleanup runs is its ScheduledJob's schedule, editable in Desk. */
@ConfigurationProperties(prefix = "baobab.exceptions")
public class BaobabExceptionLogProperties {

    private int retentionDays = 14;

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }
}
