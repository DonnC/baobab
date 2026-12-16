package com.baobab.core.hooks;

import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskDecorator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.resilience.annotation.EnableResilientMethods;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/** Also turns on {@code @Retryable} and {@code @ConcurrencyLimit} for the beans of installed apps. */
@Configuration
@EnableAsync
@EnableResilientMethods
public class BaobabAsyncConfig {

    @Bean(name = "baobabTaskExecutor")
    public Executor baobabTaskExecutor(
            @Value("${baobab.async.core-pool-size:5}") int corePoolSize,
            @Value("${baobab.async.max-pool-size:20}") int maxPoolSize,
            @Value("${baobab.async.queue-capacity:500}") int queueCapacity) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(corePoolSize);
        executor.setMaxPoolSize(maxPoolSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setVirtualThreads(true);
        executor.setThreadNamePrefix("BaobabHooks-");
        executor.setTaskDecorator(mdcTaskDecorator());
        // Work is handed over after commit; refusing it would fail a request whose data is already saved.
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }

    /** Audit envelopes are best effort: saturation must never move database work onto a request. */
    @Bean(name = "baobabAuditExecutor")
    public ThreadPoolTaskExecutor baobabAuditExecutor(
            @Value("${baobab.audit.workers:2}") int workers,
            @Value("${baobab.audit.queue-capacity:500}") int capacity) {
        return evidenceExecutor("BaobabAudit-",workers,capacity);
    }

    @Bean(name = "baobabExceptionExecutor")
    public ThreadPoolTaskExecutor baobabExceptionExecutor(
            @Value("${baobab.exception-log.workers:2}") int workers,
            @Value("${baobab.exception-log.queue-capacity:500}") int capacity) {
        return evidenceExecutor("BaobabExceptions-",workers,capacity);
    }

    private ThreadPoolTaskExecutor evidenceExecutor(String prefix,int workers,int capacity) {
        if (workers < 1 || workers > 8 || capacity < 1 || capacity > 10000)
            throw new com.baobab.core.exception.BaobabConfigurationException("Evidence workers must be 1–8 and queue capacity 1–10000");
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(workers);
        executor.setMaxPoolSize(workers);
        executor.setQueueCapacity(capacity);
        executor.setVirtualThreads(true);
        executor.setThreadNamePrefix(prefix);
        executor.setTaskDecorator(mdcTaskDecorator());
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }

    private TaskDecorator mdcTaskDecorator() {
        return runnable -> {
            Map<String, String> parentContext = MDC.getCopyOfContextMap();
            return () -> {
                Map<String, String> previousContext = MDC.getCopyOfContextMap();
                try {
                    if (parentContext == null || parentContext.isEmpty()) {
                        MDC.clear();
                    } else {
                        MDC.setContextMap(parentContext);
                    }
                    runnable.run();
                } finally {
                    if (previousContext == null || previousContext.isEmpty()) {
                        MDC.clear();
                    } else {
                        MDC.setContextMap(previousContext);
                    }
                }
            };
        };
    }
}
