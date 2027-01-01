package com.baobab.core.job;

import com.baobab.core.document.ScheduledJob;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

@Service
public class ScheduledJobService extends DocumentService<ScheduledJob> {

    public ScheduledJobService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, ScheduledJob.class);
    }

    // The scheduler claims runs with conditional updates, so cached copies would go stale.
    @Override
    protected boolean cachesDocuments() {
        return false;
    }

    /**
     * An edited schedule must parse. A paused job has no next run; a resumed one gets it back. When
     * a schedule is shortened, the scheduler moves an existing next run earlier on its next tick.
     */
    @Override
    protected void validate(ScheduledJob job) {
        job.setSchedule(job.getSchedule() == null ? null : job.getSchedule().trim());
        Instant next = nextRun(job.getSchedule(), Instant.now());
        if (Boolean.FALSE.equals(job.getEnabled())) {
            job.setNextRunAt(null);
        } else if (job.getNextRunAt() == null) {
            job.setNextRunAt(next);
        }
    }

    /**
     * The first time {@code schedule} fires after {@code after}, in the server's time zone.
     * Accepts Spring cron expressions with seconds and macros such as {@code @daily}.
     */
    public static Instant nextRun(String schedule, Instant after) {
        return nextRun(schedule, after, ZoneId.systemDefault());
    }

    /** The next run after {@code after}, reading the schedule's times in {@code zone}, such as a workspace's time zone. */
    public static Instant nextRun(String schedule, Instant after, ZoneId zone) {
        if (schedule == null || schedule.isBlank()) {
            throw new BaobabValidationException("Schedule is required.");
        }
        try {
            ZonedDateTime next = CronExpression.parse(schedule.trim()).next(after.atZone(zone));
            if (next == null) {
                throw new BaobabValidationException("Schedule " + schedule + " never runs.");
            }
            return next.toInstant();
        } catch (IllegalArgumentException exception) {
            throw new BaobabValidationException("Schedule " + schedule + " is not a valid cron expression: "
                    + exception.getMessage());
        }
    }
}
