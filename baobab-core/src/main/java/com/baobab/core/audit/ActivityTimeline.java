package com.baobab.core.audit;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a person did, or what happened to a record, oldest first.
 *
 * @param more there are later steps than these; ask again from the last one's time
 */
public record ActivityTimeline(Instant from, Instant to, List<Session> sessions, List<ActivityStep> steps, boolean more) {

    /** @param estimated no sign-in was recorded with these steps, so their times decide that they belong together */
    public record Session(String id, String actor, Instant from, Instant to, @Nullable String clientIp, @Nullable String userAgent,
            boolean estimated) {
    }
}
