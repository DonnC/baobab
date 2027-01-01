package com.example.playwrightdemo.automation;

import com.baobab.core.Baobab;
import com.baobab.core.automation.AutomationDefinition;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Starts the demo bot every hour, as an ordinary Scheduled Job: administrators see it under Scheduled Jobs, change
 * its time or pause it there. Opt-in, so installing the app never visits the public test site on its own.
 *
 * <p>The run is started as the bot's own user (its "bot profile"), so what the bot may do is what that user's roles
 * allow, and its history shows that user.
 */
@Component("playwright-demoSchedule")
@ConditionalOnProperty(name = {"baobab.automation.enabled", "baobab.rpa.java-rpa-playwright.schedule-enabled"}, havingValue = "true")
public class DemoSchedule {
    private final String bot;
    private final String tenant;
    private final String botUser;

    public DemoSchedule(@Qualifier("playwright-demoWorkflow") AutomationDefinition workflow,
                        @Value("${baobab.rpa.java-rpa-playwright.tenant:default}") String tenant,
                        @Value("${baobab.rpa.java-rpa-playwright.actor}") String botUser) {
        this.bot = workflow.name();
        this.tenant = tenant;
        this.botUser = botUser;
    }

    /** One run per hourly slot, and none while the last one is still going. */
    @BaobabJob(schedule = "@hourly", description = "Starts the Playwright demo bot")
    public void start(Map<String, Object> job) {
        TenantContext.runAs(new TenantExecution(tenant, botUser, Set.of(), false), () -> {
            if (Baobab.bots().busy(bot)) return;
            // The slot is the key: a job that runs twice for the same slot still starts one run.
            Baobab.bots().start(bot, null, "schedule:" + job.get("scheduled_job") + ":" + job.get("scheduled_at"),
                    Map.of("scheduledAt", String.valueOf(job.get("scheduled_at"))));
        });
    }
}
