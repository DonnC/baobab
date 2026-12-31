package com.baobab.server.shared;

import com.baobab.core.job.JobQueuedEvent;
import com.baobab.core.job.JobWorker;
import com.baobab.core.siteevent.BaobabOnSiteEvent;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.SiteEvent;
import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * A job added on one server starts on any server with a free worker at once, instead of at that server's next
 * regular check (up to {@code baobab.jobs.idle-poll-max} on an idle server). After the job's transaction commits this
 * server sends the site event {@value #TOPIC}; the others look for waiting jobs. Jobs added together, such as ten
 * thousand from one import, send one message per {@value #MERGE_MILLIS} milliseconds, not one each. The message
 * carries nothing: the jobs are claimed from the database as before, and the regular check still catches a missed one.
 */
@Component
public class SiteWideJobWake {

    private static final Logger log = LoggerFactory.getLogger(SiteWideJobWake.class);
    public static final String TOPIC = "baobab.jobs-waiting";
    static final long MERGE_MILLIS = 100;

    private final ObjectProvider<BaobabSiteEvents> siteEvents;
    private final ObjectProvider<JobWorker> worker;
    private final AtomicBoolean pending = new AtomicBoolean();
    private final ScheduledExecutorService sender = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "baobab-job-wake-others");
        thread.setDaemon(true);
        return thread;
    });

    public SiteWideJobWake(ObjectProvider<BaobabSiteEvents> siteEvents, ObjectProvider<JobWorker> worker) {
        this.siteEvents = siteEvents;
        this.worker = worker;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void queued(JobQueuedEvent queued) {
        BaobabSiteEvents events = siteEvents.getIfAvailable();
        if (events == null || !events.sharedBetweenServers() || !pending.compareAndSet(false, true)) return;
        try {
            sender.schedule(() -> {
                pending.set(false);
                try {
                    events.publishSiteWide(TOPIC, Map.of());
                } catch (RuntimeException failure) {
                    log.debug("Could not wake the other servers for new jobs; their regular check finds them: {}", failure.getMessage());
                }
            }, MERGE_MILLIS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException closing) {
            pending.set(false);
        }
    }

    @BaobabOnSiteEvent(TOPIC)
    void waitingElsewhere(SiteEvent event) {
        JobWorker jobs = worker.getIfAvailable();
        if (!event.fromHere() && jobs != null) jobs.wake();
    }

    @PreDestroy
    void close() {
        sender.shutdownNow();
    }
}
