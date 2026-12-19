package com.baobab.server.notification;

import com.baobab.core.exception.BaobabConfigurationException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

@Configuration
@EnableConfigurationProperties(BaobabNotificationProperties.class)
public class NotificationConfiguration {

    /**
     * Bounded and never caller-runs: a full queue leaves deliveries Queued in the database, where the sweeper finds
     * them, so a burst of notifications never slows the request that caused it.
     */
    @Bean(name = "baobabNotificationExecutor")
    @Qualifier("baobabNotificationExecutor")
    public ThreadPoolTaskExecutor baobabNotificationExecutor(BaobabNotificationProperties properties) {
        if (properties.getWorkers() < 1 || properties.getWorkers() > 16 || properties.getQueueCapacity() < 1)
            throw new BaobabConfigurationException("baobab.notifications.workers must be 1-16 and queue-capacity at least 1.");
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.getWorkers());
        executor.setMaxPoolSize(properties.getWorkers());
        executor.setQueueCapacity(properties.getQueueCapacity());
        executor.setVirtualThreads(true);
        executor.setThreadNamePrefix("BaobabNotify-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }
}
