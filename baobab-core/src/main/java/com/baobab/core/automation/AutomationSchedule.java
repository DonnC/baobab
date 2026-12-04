package com.baobab.core.automation;

import java.time.Instant;

/** Fixed UTC intervals. Apps may use their own cron/timezone adapters with the same slot business key. */
public record AutomationSchedule(String name, String tenant, String actor, AutomationDefinition definition,
                                 Instant firstAt, long intervalSeconds, Overlap overlap, CatchUp catchUp) {
    public enum Overlap { QUEUE, SKIP, REJECT }
    public enum CatchUp { EACH, LATEST }
    public AutomationSchedule {
        if (name == null || !name.matches("[a-zA-Z0-9_.-]{1,100}") || tenant == null || actor == null || definition == null
            || firstAt == null || intervalSeconds < 1 || overlap == null || catchUp == null) throw new IllegalArgumentException("Invalid schedule");
    }
}
