package com.baobab.core.hooks;

import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskDecorator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

@Configuration
@EnableAsync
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
        executor.setThreadNamePrefix("BaobabHooks-");
        executor.setTaskDecorator(mdcTaskDecorator());
        // Work is handed over after commit; refusing it would fail a request whose data is already saved.
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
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
