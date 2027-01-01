package com.baobab.server.testing;

import com.baobab.core.exception.BaobabJobException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobContinuation;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.JobOptions;
import com.baobab.core.job.JobWorkload;
import com.baobab.core.job.JobResult;
import com.baobab.core.job.JobContext;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.core.service.ExceptionLogService;
import java.time.Duration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.*;

/** Bounded simulated workloads, only in the guarded disposable loopback test profile. */
@RestController("backgroundJobReview")
@Profile("load-test")
public class BackgroundJobReview {
    private final JobManager jobs;
    private final BaobabExceptionLogger logger;
    private final ExceptionLogService exceptions;
    public BackgroundJobReview(JobManager jobs, BaobabExceptionLogger logger, ExceptionLogService exceptions) { this.jobs = jobs; this.logger = logger; this.exceptions = exceptions; }

    @PostMapping("/api/testing/jobs/review")
    @PreAuthorize("hasPermission('BackgroundJob', 'READ') and hasPermission('BackgroundJob', 'WRITE')")
    public synchronized Map<String, Object> seed() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 28; i++) names.add(jobs.enqueue("backgroundJobReview", "quickTask", Map.of("label", "Review task " + (i + 1), "kind", "simulation", "recordCount", (i + 1) * 25), JobOptions.builder().label("Review task " + (i + 1)).workload(JobWorkload.SHORT).build()));
        for (int i = 0; i < 4; i++) names.add(jobs.enqueue("backgroundJobReview", "failureExample", Map.of("label", "Failure example " + (i + 1), "kind", "simulation"), JobOptions.builder().label("Failure example " + (i + 1)).workload(JobWorkload.SHORT).build()));
        for (int i = 0; i < 4; i++) names.add(jobs.enqueue("backgroundJobReview", "chunkedTask", Map.of("label", "Chunked task " + (i + 1), "kind", "simulation", "step", 0), JobOptions.builder().label("Chunked task " + (i + 1)).queue(i == 0 ? "reports" : JobWorkload.LONG.queueName()).timeout(Duration.ofMinutes(5)).build()));
        return Map.of("jobs", names, "exceptions", seedExceptions(), "scope", "Simulated work on the disposable review server; no notifications or external requests are sent");
    }

    private List<String> seedExceptions() {
        var names = new ArrayList<String>();
        var levels = List.of(org.slf4j.event.Level.ERROR, org.slf4j.event.Level.WARN, org.slf4j.event.Level.INFO);
        var sources = List.of("api", "job", "hook", "review-worker");
        var titles = List.of("Task validation failed", "Remote service unavailable", "File parsing failed", "Session check rejected");
        for (int index=0; index<36; index++) {
            String key=""+(char)('A'+index/26)+(char)('A'+index%26);
            String title="[Review] "+titles.get(index%titles.size())+" — "+key;
            var command=BaobabExceptionLogger.ExceptionLogCommand.builder(title)
                    .source(sources.get(index%sources.size())).level(levels.get(index%levels.size()).name())
                    .errorCode("REVIEW-"+key).exceptionClass(BaobabValidationException.class.getName())
                    .message("Simulated diagnostic record for the disposable review workspace")
                    .rootCause("Required project reference was missing in the review fixture")
                    .origin("com.baobab.review.TaskProcessor.process(TaskProcessor.java:42)")
                    .stackTrace("com.baobab.core.exception.BaobabValidationException: Simulated review failure\n    at com.baobab.review.TaskProcessor.process(TaskProcessor.java:42)\n    at com.baobab.review.ReviewWorkflow.run(ReviewWorkflow.java:18)")
                    .requestContext("POST","/api/review/tasks",null,Map.of("Authorization","review-sensitive-header"))
                    .caller("review-request-"+key,"127.0.0.1","Baobab review fixture")
                    .snapshot(Map.of("record","Task "+key,"password","review-sensitive-password","steps",List.of(Map.of("token","review-sensitive-token"))))
                    .build();
            var entry=logger.logSync(command);entry.setServer("review-server");exceptions.save(entry);
            names.add(entry.getName());
            if(index<12) for(int repeat=0;repeat<3;repeat++) logger.logSync(command);
        }
        return names;
    }

    @BaobabJob public JobResult quickTask(Map<String, Object> args) { return JobResult.json(Map.of("processed", args.get("recordCount"), "kind", "simulation")); }
    @BaobabJob public void failureExample(Map<String, Object> args) { throw new BaobabJobException(BaobabJobException.Reason.EXECUTION_FAILED, "Simulated request failure for Desk review; no external request was sent."); }

    @BaobabJob(resumable = true)
    public JobContinuation chunkedTask(JobContext context) throws InterruptedException {
        var args = context.arguments();
        context.checkActive();
        Thread.sleep(100); // Simulate bounded waiting without contacting an external service.
        int step = ((Number) args.getOrDefault("step", 0)).intValue() + 1;
        context.checkpoint(Map.of("step", step));
        if (step >= 600) { context.result(JobResult.json(Map.of("steps", step))); return JobContinuation.done(); }
        Map<String,Object> next = new LinkedHashMap<>(args); next.put("step", step);
        return new JobContinuation(false, step * 100 / 600, next);
    }
}
