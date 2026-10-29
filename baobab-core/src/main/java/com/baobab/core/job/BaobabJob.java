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
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface BaobabJob {
}
