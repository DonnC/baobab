package com.baobab.core.job;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.util.*;

/** Named worker allocations. Sites can add queues without changing framework enums. */
@Component
public class JobQueues {
    public static final String SHORT = "short", NORMAL = "normal", LONG = "long";
    private final Map<String,Integer> workers;
    public JobQueues(@Value("${baobab.jobs.queues:short:1,normal:${baobab.jobs.workers:2},long:1,reports:2}") String specification) {
        Map<String,Integer> parsed = new LinkedHashMap<>();
        for (String entry : specification.split(",")) {
            String[] pair = entry.trim().split(":", -1);
            if (pair.length != 2) throw new com.baobab.core.exception.BaobabValidationException("Job queues use name:workers pairs");
            String name = validateName(pair[0]); int count;
            try { count = Integer.parseInt(pair[1]); }
            catch (NumberFormatException error) { throw new com.baobab.core.exception.BaobabConfigurationException("Job queue worker count must be an integer", error); }
            if (count < 0 || count > 16 || parsed.putIfAbsent(name,count) != null) throw new com.baobab.core.exception.BaobabValidationException("Each job queue needs a unique name and 0–16 workers");
        }
        if (!parsed.containsKey(JobWorkload.NORMAL.queueName()) || parsed.values().stream().mapToInt(Integer::intValue).sum() > 64) throw new com.baobab.core.exception.BaobabValidationException("Job queues require normal and at most 64 total workers");
        workers = Collections.unmodifiableMap(parsed);
    }
    public Map<String,Integer> workers() { return workers; }
    /** Report and list exports run on the "reports" queue when one is configured, so they never hold up imports or other long work. */
    public static final String REPORTS = "reports";
    public String reports() { return workers.containsKey(REPORTS) ? REPORTS : null; }
    public void require(String queue) { if (!workers.containsKey(queue)) throw new com.baobab.core.exception.BaobabValidationException("No workers configured for job queue " + queue); }
    public static String validateName(String queue) {
        if (queue == null || !queue.matches("[a-z][a-z0-9_-]{0,63}")) throw new com.baobab.core.exception.BaobabValidationException("Job queue names use 1–64 lowercase letters, digits, underscores or hyphens, starting with a letter");
        return queue;
    }
}
