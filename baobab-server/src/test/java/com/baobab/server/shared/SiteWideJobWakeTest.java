package com.baobab.server.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.baobab.core.job.JobQueuedEvent;
import com.baobab.core.job.JobWorker;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.MemorySiteEventTransport;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

class SiteWideJobWakeTest {

    @Test
    void jobsAddedOnOneServerWakeTheOthersWithOneMessagePerBurst() throws Exception {
        TestSiteBus bus = new TestSiteBus();
        JobWorker workerA = mock(JobWorker.class);
        JobWorker workerB = mock(JobWorker.class);
        SiteWideJobWake a = wake(bus.server(), workerA);
        SiteWideJobWake b = wake(bus.server(), workerB);
        try {
            for (int i = 0; i < 10_000; i++) a.queued(new JobQueuedEvent("import-row"));

            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> verify(workerB, atLeastOnce()).wake());
            Thread.sleep(3 * SiteWideJobWake.MERGE_MILLIS);
            verify(workerB, atMost(3)).wake();
            verify(workerA, never()).wake(); // its own jobs already woke it
        } finally {
            a.close();
            b.close();
        }
    }

    @Test
    void withoutRedisNothingIsSent() {
        JobWorker worker = mock(JobWorker.class);
        BaobabSiteEvents local = new BaobabSiteEvents(new MemorySiteEventTransport());
        SiteWideJobWake wake = wake(local, worker);
        wake.queued(new JobQueuedEvent("x"));
        assertThat(local.sharedBetweenServers()).isFalse();
        verify(worker, never()).wake();
        wake.close();
    }

    private static SiteWideJobWake wake(BaobabSiteEvents events, JobWorker worker) {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        beans.registerSingleton("events", events);
        beans.registerSingleton("worker", worker);
        SiteWideJobWake wake = new SiteWideJobWake(beans.getBeanProvider(BaobabSiteEvents.class), beans.getBeanProvider(JobWorker.class));
        events.subscribe(SiteWideJobWake.TOPIC, wake::waitingElsewhere);
        return wake;
    }
}
