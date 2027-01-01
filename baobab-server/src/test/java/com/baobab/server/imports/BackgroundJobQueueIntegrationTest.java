package com.baobab.server.imports;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.job.*;
import com.baobab.core.security.*;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.server.BaobabServerApplication;
import java.time.Duration;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(classes=BaobabServerApplication.class,properties={"baobab.jobs.initial-delay=3600000", "baobab.jobs.recovery-delay-seconds=5", "baobab.jobs.queues=short:1,normal:2,long:1,reports:1"})
@ActiveProfiles("test")
@Import(BackgroundJobQueueIntegrationTest.Config.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class BackgroundJobQueueIntegrationTest {
    @Autowired JobManager manager;
    @Autowired BackgroundJobQueue queue;
    @Autowired JobWorker worker;
    @Autowired BackgroundJobService jobs;
    @Autowired JdbcTemplate jdbc;
    @Autowired BaobabListQueryPlanner planner;
    @Autowired Probe probe;
    @TestConfiguration static class Config { @Bean("queueProbe") Probe probe(){return new Probe();} }
    public static class Probe {
        final List<String> visits=new CopyOnWriteArrayList<>();
        @BaobabJob(resumable=true) public JobContinuation chunk(Map<String,Object> args) {
            visits.add(String.valueOf(args.get("actor")));return visits.stream().filter(String.valueOf(args.get("actor"))::equals).count()<3?JobContinuation.again(33):JobContinuation.done();
        }
        @BaobabJob public void ordinary(){visits.add("ordinary");}
        @BaobabJob public JobResult report(JobContext context){return JobResult.json(Map.of("job",context.name(),"count",context.arguments().get("count")));}
        @BaobabJob(resumable=true) public JobContinuation checkpoint(JobContext context){
            int step=((Number)context.checkpoint().getOrDefault("step",0)).intValue()+1;
            context.checkpoint(Map.of("step",step));
            if(step==2){context.result(JobResult.json(Map.of("processed",2)));return JobContinuation.done();}
            return JobContinuation.again(50);
        }
        @BaobabJob public void slow() throws InterruptedException {Thread.sleep(10000);}
        @BaobabJob(queue=JobQueues.SHORT,label="Periodic report",timeoutMillis=90000)
        public void annotated(){visits.add("annotated");}
        volatile CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        @BaobabJob public void ignoresInterrupt(){
            entered.countDown();
            while(release.getCount()>0){try{release.await();}catch(InterruptedException ignored){/* Simulated uncooperative library. */}}
        }
    }
    @BeforeEach void clean() {queue.next();jdbc.update("DELETE FROM "+table());jdbc.update("DELETE FROM baobab_job_workload_lane");probe.visits.clear();}
    private String table(){return planner.sqlDialect().tableName("tabBackgroundJob");}
    private String enqueue(String actor,String method){return TenantContext.callAs(new TenantExecution("default",actor,Set.of(),false),()->manager.enqueue("queueProbe",method,Map.of("actor",actor)));}
    private BackgroundJob get(String name){return TenantContext.callAs(TenantContext.system("default"),()->jobs.getDocument("BackgroundJob",name).orElseThrow());}
    @Test void chunkContinuationsYieldToAnotherOwner() {
        String first=enqueue("owner-a","chunk"),second=enqueue("owner-b","chunk");
        assertThat(worker.runNext()).isTrue();assertThat(worker.runNext()).isTrue();
        assertThat(probe.visits).containsExactly("owner-a","owner-b");
        for(int i=0;i<8 && worker.runNext();i++){}
        assertThat(get(first).getStatus()).isEqualTo("Completed");assertThat(get(second).getStatus()).isEqualTo("Completed");
    }
    @Test void concurrentClaimersDoNotTakeTheSameOwnerOrJob() throws Exception {
        enqueue("owner-a","chunk");enqueue("owner-a","chunk");enqueue("owner-b","chunk");
        var pool=Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(()->queue.next());var b=pool.submit(()->queue.next());
            var first=a.get(10,TimeUnit.SECONDS);var second=b.get(10,TimeUnit.SECONDS);
            assertThat(first).isNotNull();assertThat(second).isNotNull();assertThat(first.name()).isNotEqualTo(second.name());
            assertThat(Set.of(get(first.name()).getOwner(),get(second.name()).getOwner())).containsExactlyInAnyOrder("owner-a","owner-b");
        } finally {pool.shutdownNow();}
    }
    @Test void jobsInTheirOwnLanesRunSideBySideEvenForOneOwner() {
        // One owner, two lanes: both are claimed at once. Without a lane the second waits for the first.
        TenantContext.runAs(TenantContext.system("default"),()->{
            manager.enqueue("queueProbe","ordinary",Map.of(),JobOptions.builder().lane("record-1").build());
            manager.enqueue("queueProbe","ordinary",Map.of(),JobOptions.builder().lane("record-2").build());
            manager.enqueue("queueProbe","ordinary",Map.of(),JobOptions.builder().build());
            manager.enqueue("queueProbe","ordinary",Map.of(),JobOptions.builder().build());
        });
        var first=queue.next();var second=queue.next();var third=queue.next();var fourth=queue.next();
        assertThat(first).isNotNull();assertThat(second).isNotNull();assertThat(third).isNotNull();
        assertThat(fourth).isNull();
        assertThat(List.of(String.valueOf(get(first.name()).getLane()),String.valueOf(get(second.name()).getLane()),String.valueOf(get(third.name()).getLane())))
                .containsExactlyInAnyOrder("record-1","record-2","null");
        // Once nothing is queued or running in a lane, the lane is forgotten.
        jdbc.update("UPDATE "+table()+" SET status='Completed'");
        assertThat(queue.forgetIdleLanes()).isGreaterThanOrEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM baobab_job_workload_lane",Long.class)).isZero();
    }
    @Test void customQueuesDoNotBlockShortWorkFromTheSameOwner() {
        TenantContext.runAs(TenantContext.system("default"),()->{
            String report=manager.enqueue("queueProbe","ordinary",Map.of(),JobOptions.builder().queue("reports").label("Daily report").build());
            String quick=manager.enqueue("queueProbe","ordinary",Map.of(),JobOptions.builder().workload(JobWorkload.SHORT).build());
            assertThat(queue.next("reports").name()).isEqualTo(report);
            assertThat(queue.next(JobWorkload.SHORT).name()).isEqualTo(quick);
            assertThat(get(report).fieldValue("label")).isEqualTo("Daily report");
            assertThatThrownBy(()->manager.enqueue("queueProbe","ordinary",Map.of(),JobOptions.builder().queue("unconfigured").build())).hasMessageContaining("No workers configured");
        });
    }
    @Test void resultsAndCheckpointsSurviveQueueYields() {
        TenantContext.runAs(TenantContext.system("default"),()->{
            String name=manager.enqueue("queueProbe","checkpoint");
            assertThat(worker.runNext()).isTrue();assertThat(manager.result(name)).isEmpty();
            assertThat(get(name).fieldValue("checkpoint_json").toString()).contains("1");
            assertThat(worker.runNext()).isTrue();
            assertThat(manager.result(name).orElseThrow().value()).isEqualTo(Map.of("processed",2));
            String report=manager.enqueue("queueProbe","report",Map.of("count",3000));worker.runNext();
            assertThat(manager.result(report).orElseThrow().value()).isEqualTo(Map.of("job",report,"count",3000));
        });
    }
    @Test void customExecutionDurationInterruptsAndFailsWithoutLeakingInterruptToNextJob() {
        TenantContext.runAs(TenantContext.system("default"),()->{
            String name=manager.enqueue("queueProbe","slow",Map.of(),JobOptions.builder().timeout(Duration.ofMillis(25)).build());
            long started=System.nanoTime();assertThat(worker.runNext()).isTrue();
            assertThat(Duration.ofNanos(System.nanoTime()-started).toSeconds()).isLessThan(5);
            assertThat(get(name).getStatus()).isEqualTo("Failed");assertThat(get(name).getErrorLog()).contains("duration exceeded");
            assertThat(Thread.currentThread().isInterrupted()).isFalse();
            String quick=manager.enqueue("queueProbe","ordinary");worker.runNext();assertThat(get(quick).getStatus()).isEqualTo("Completed");
        });
    }
    @Test void annotationDefaultsApplyToTheSameEnqueuePathUsedByScheduledRuns() {
        TenantContext.runAs(TenantContext.system("default"),()->{
            String name=manager.enqueue("queueProbe","annotated",Map.of("scheduled_job","queueProbe.annotated"));
            BackgroundJob job=get(name);
            assertThat(job.getQueueName()).isEqualTo(JobQueues.SHORT);
            assertThat(job.getLabel()).isEqualTo("Periodic report");
            assertThat(((Number)job.fieldValue("timeout_millis")).longValue()).isEqualTo(90000);
            assertThat(worker.runNext()).isTrue();assertThat(probe.visits).contains("annotated");
        });
    }
    @Test void expiredUncooperativeCodeKeepsItsExecutionFenceUntilItExits() throws Exception {
        probe.entered=new CountDownLatch(1);probe.release=new CountDownLatch(1);
        String name=TenantContext.callAs(TenantContext.system("default"),()->manager.enqueue("queueProbe","ignoresInterrupt",Map.of(),JobOptions.builder().timeout(Duration.ofMillis(25)).build()));
        var executor=Executors.newSingleThreadExecutor();
        try {
            var running=executor.submit(()->worker.runNext());
            assertThat(probe.entered.await(5,TimeUnit.SECONDS)).isTrue();
            assertThat(probe.release.await(5200,TimeUnit.MILLISECONDS)).isFalse();
            assertThat(queue.next()).isNull();
            probe.release.countDown();assertThat(running.get(5,TimeUnit.SECONDS)).isTrue();
            assertThat(get(name).getErrorLog()).contains("duration exceeded");
        } finally {probe.release.countDown();executor.shutdownNow();}
    }
    @Test void staleClaimsAreFencedAndOnlyResumableMethodsRecover() {
        String name=enqueue("owner-a","chunk");var stale=queue.next();age(name);
        var recovered=queue.next();assertThat(recovered.recovered()).isTrue();
        queue.execute(stale,job->probe.visits.add("stale"));assertThat(probe.visits).isEmpty();
        queue.execute(recovered,job->{job.setStatus("Queued");job.setProgress(1);});
        for(int i=0;i<6 && worker.runNext();i++){}
        assertThat(get(name).getStatus()).isEqualTo("Completed");
        String ordinary=enqueue("owner-a","ordinary");queue.next();age(ordinary);worker.runNext();
        assertThat(get(ordinary).getStatus()).isEqualTo("Failed");assertThat(probe.visits).doesNotContain("ordinary");
    }
    @Test void aLiveExecutionFencePreventsRecoveryOnAnotherWorker() throws Exception {
        String name=enqueue("owner-a","chunk");var claim=queue.next();age(name);
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var pool=Executors.newSingleThreadExecutor();
        try {
            var active=pool.submit(()->queue.execute(claim,job->{entered.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}job.setStatus("Completed");}));
            assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();assertThat(queue.next()).isNull();release.countDown();active.get(5,TimeUnit.SECONDS);
            assertThat(get(name).getStatus()).isEqualTo("Completed");
        } finally {release.countDown();pool.shutdownNow();}
    }
    private void age(String name){jdbc.update("UPDATE "+table()+" SET modified_at=? WHERE name=?",planner.sqlDialect().jdbcValue(Instant.now().minusSeconds(60)),name);}
}
