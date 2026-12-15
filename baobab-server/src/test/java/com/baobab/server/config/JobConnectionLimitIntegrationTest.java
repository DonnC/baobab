package com.baobab.server.config;

import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.JobWorker;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** More workers than the connection pool can serve: jobs take turns and the rest of the server keeps its connections. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = {
        "baobab.datasource.maximum-pool-size=5", "baobab.datasource.connection-timeout-ms=1500",
        "baobab.jobs.queues=normal:5", "baobab.jobs.initial-delay=3600000"})
@ActiveProfiles("test")
@Import(JobConnectionLimitIntegrationTest.Jobs.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class JobConnectionLimitIntegrationTest {
    @Autowired private JobManager jobs;
    @Autowired private JobWorker worker;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BaobabDB db;
    @Autowired private Probe probe;

    @TestConfiguration
    static class Jobs {
        @Bean("poolProbe")
        Probe poolProbe(JdbcTemplate jdbc) {
            return new Probe(jdbc);
        }
    }

    public static class Probe {
        private final JdbcTemplate jdbc;
        final AtomicInteger running = new AtomicInteger();

        Probe(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @BaobabJob
        public void work() throws InterruptedException {
            running.incrementAndGet();
            try {
                Thread.sleep(400);   // every worker holds its fence before any of them reads
                jdbc.queryForObject("SELECT 1", Integer.class);
            } finally {
                running.decrementAndGet();
            }
        }
    }

    @Test
    void everyJobFinishesAndRequestsStillGetAConnection() throws Exception {
        List<String> names = IntStream.range(0, 5).mapToObj(index -> TenantContext.callAs(
                new TenantExecution("default", "owner-" + index, Set.of(), false), () -> jobs.enqueue("poolProbe", "work"))).toList();
        worker.executeQueuedJobs();
        Thread.sleep(200);
        long started = System.nanoTime();
        assertThat(jdbc.queryForObject("SELECT 1", Integer.class)).isEqualTo(1);
        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(300);

        for (int i = 0; i < 100 && unfinished() > 0; i++) Thread.sleep(100);
        assertThat(jdbc.queryForList("SELECT status FROM " + db.table("BackgroundJob") + " WHERE job_class = 'poolProbe'", String.class))
                .hasSize(names.size()).containsOnly("Completed");
    }

    private int unfinished() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("BackgroundJob")
                + " WHERE job_class = 'poolProbe' AND status IN ('Queued', 'Running')", Integer.class);
    }
}
