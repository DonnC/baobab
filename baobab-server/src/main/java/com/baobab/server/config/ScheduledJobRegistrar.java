package com.baobab.server.config;

import com.baobab.core.document.ScheduledJob;
import com.baobab.core.job.BackgroundJobService;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.ScheduledJobService;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Registers every {@code @BaobabJob(schedule = ...)} method as a ScheduledJob at startup, after the
 * schema exists. Administrator changes to the schedule and enabled flag are kept; a schedule that
 * still equals the code's previous default follows the new default. Rows whose method no longer
 * exists are switched off. Also fails jobs a stopped server left Running.
 */
@Component
@Order(230)
@Slf4j
public class ScheduledJobRegistrar implements ApplicationRunner {

    static final String NOT_IN_CODE = "Not found in code";

    private final ApplicationContext context;
    private final ScheduledJobService scheduledJobService;
    private final BackgroundJobService backgroundJobService;
    @Value("${baobab.scheduling.enabled:true}")
    private boolean schedulingEnabled = true;

    public ScheduledJobRegistrar(
            ApplicationContext context,
            ScheduledJobService scheduledJobService,
            BackgroundJobService backgroundJobService) {
        this.context = context;
        this.scheduledJobService = scheduledJobService;
        this.backgroundJobService = backgroundJobService;
    }

    record Registration(String beanName, String methodName, String schedule, String description) {
        String jobName() {
            return beanName + "." + methodName;
        }
    }

    @Override
    public void run(ApplicationArguments args) {
        TenantContext.runAs(TenantContext.system(null), () -> {
            // The shared worker recovers only unlocked, stale executions. A new server must not
            // mark another server's live job Failed during startup.
            List<Registration> registrations = discover();
            registrations.forEach(this::upsert);
            switchOffMissing(registrations.stream().map(Registration::jobName).collect(Collectors.toSet()));
        });
    }

    List<Registration> discover() {
        List<Registration> registrations = new ArrayList<>();
        for (String beanName : context.getBeanDefinitionNames()) {
            Class<?> type = context.getType(beanName);
            if (type == null) {
                continue;
            }
            for (Method method : ClassUtils.getUserClass(type).getMethods()) {
                BaobabJob job = AnnotatedElementUtils.findMergedAnnotation(method, BaobabJob.class);
                if (job == null || job.schedule().isBlank()) {
                    continue;
                }
                try {
                    ScheduledJobService.nextRun(job.schedule(), Instant.now());
                    registrations.add(new Registration(beanName, method.getName(), job.schedule().trim(), job.description()));
                } catch (RuntimeException invalid) {
                    log.error("Skipping scheduled job {}.{}: {}", beanName, method.getName(), invalid.getMessage());
                }
            }
        }
        return registrations;
    }

    private void upsert(Registration registration) {
        ScheduledJob job = scheduledJobService.getDocument(BaobabConstants.Resources.SCHEDULED_JOB, registration.jobName())
                .orElse(null);
        if (job == null) {
            job = new ScheduledJob();
            job.setJobName(registration.jobName());
            job.setEnabled(true);
            job.setSchedule(registration.schedule());
        } else if (NOT_IN_CODE.equals(job.getLastStatus())) {
            job.setEnabled(true);
            job.setLastStatus(null);
        } else if (Objects.equals(job.getSchedule(), job.getDefaultSchedule())
                && Objects.equals(job.getBeanName(), registration.beanName())
                && Objects.equals(job.getMethodName(), registration.methodName())
                && Objects.equals(job.getDefaultSchedule(), registration.schedule())
                && Objects.equals(job.getDescription(), registration.description())) {
            return;
        }
        if (Objects.equals(job.getSchedule(), job.getDefaultSchedule())
                && !Objects.equals(job.getSchedule(), registration.schedule())) {
            job.setSchedule(registration.schedule());
            job.setNextRunAt(null);
        }
        job.setBeanName(registration.beanName());
        job.setMethodName(registration.methodName());
        job.setDefaultSchedule(registration.schedule());
        job.setDescription(registration.description());
        scheduledJobService.save(job);
    }

    private void switchOffMissing(Set<String> registered) {
        for (ScheduledJob job : BaobabPages.all(
                (filters, order, size) -> scheduledJobService.getList(BaobabConstants.Resources.SCHEDULED_JOB, filters, order, size, 0), List.of())) {
            if (!registered.contains(job.getJobName()) && !NOT_IN_CODE.equals(job.getLastStatus())) {
                job.setEnabled(false);
                job.setLastStatus(NOT_IN_CODE);
                scheduledJobService.save(job);
            }
        }
    }
}
