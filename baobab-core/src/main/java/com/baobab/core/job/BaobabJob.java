package com.baobab.core.job;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a public Spring bean method that background jobs may run. The worker refuses any
 * other method, because a queued job names its bean and method as data and runs as the system.
 * The method takes no arguments or a single {@code Map<String, Object>} of job arguments.
 *
 * <p>With a {@link #schedule()}, the method is also registered as a {@code ScheduledJob} and
 * queued on that schedule. Administrators can pause it or change its schedule in Desk.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface BaobabJob {

    /**
     * Default schedule as a Spring cron expression with seconds ({@code "0 0 2 * * *"}) or a
     * macro such as {@code "@hourly"} or {@code "@daily"}. Empty means queued only on demand.
     */
    String schedule() default "";

    /** What the job does, shown with its schedule in Desk. */
    String description() default "";
}
