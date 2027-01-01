package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.core.utils.BaobabUpgradeMaintenance;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import tools.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/** Experimental engine is opt-in; does not change the existing background-job implementation. */
@Configuration
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
public class AutomationConfiguration {
    @Bean JdbcAutomationStore automationStore(JdbcTemplate jdbc, ObjectMapper mapper) { return new JdbcAutomationStore(jdbc, mapper); }
    @Bean AutomationEngine automationEngine(JdbcAutomationStore store, ObjectMapper mapper) { return new AutomationEngine(store, mapper, Clock.systemUTC()); }
    @Bean @Lazy NativeAutomationExecutor nativeAutomationExecutor(AutomationEngine engine, JdbcAutomationStore store,
            ObjectProvider<AutomationStep> handlers, ObjectProvider<AutomationResourceProvider> providers,
            ObjectProvider<BaobabExceptionLogger> exceptionLoggers,
            @Value("${baobab.automation.environments:}") String environments) {
        var resources = providers.orderedStream().toList();
        resources.forEach(provider -> store.registerResource(provider.key()));
        return new NativeAutomationExecutor(engine, handlers.orderedStream().toList(), resources,
            Arrays.stream(environments.split(",")).map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet()))
            .onFailure((context,failure)->{
                var logger=exceptionLoggers.getIfAvailable();
                if (logger!=null) logger.logAsync(BaobabExceptionLogger.ExceptionLogCommand.builder("Automation step failed")
                    .source("automation").errorCode(failure instanceof AutomationException expected?expected.code():"HANDLER_EXCEPTION")
                    .throwable(failure).referenceType("AutomationRun").referenceId(UUID.fromString(context.runId()))
                    .snapshot(Map.of("operationKey",context.operationKey())).build());
            });
    }
    @Bean(destroyMethod = "close") @Lazy AutomationDispatcher automationDispatcher(JdbcAutomationStore store, AutomationEngine engine,
            NativeAutomationExecutor executor, ObjectProvider<AutomationDelivery> destinations,
            ObjectProvider<AutomationSchedule> schedules, ObjectProvider<AutomationTriggers> automationTriggers,
            @Value("${baobab.bootstrap.workspaceRoot:${baobab.bootstrap.workspace-root:}}") String workspaceRoot,
            @Value("${baobab.automation.concurrency:4}") int concurrency) {
        var dispatcher = new AutomationDispatcher(store, engine, executor, destinations.orderedStream().toList(), concurrency);
        dispatcher.executionAllowed(() -> !BaobabUpgradeMaintenance.isActive(Path.of(workspaceRoot)));
        var timed = new AutomationSchedules(store, engine, schedules.orderedStream().toList(), Clock.systemUTC());
        dispatcher.beforeScan(() -> {
            timed.tick();
            var triggers = automationTriggers.getIfAvailable();
            if (triggers != null) triggers.tick();
        });
        return dispatcher;
    }
    @Bean ApplicationListener<ApplicationReadyEvent> automationStarter(
            ObjectProvider<AutomationDispatcher> dispatcher,
            @Value("${baobab.automation.dispatch-enabled:true}") boolean enabled,
            @Value("${baobab.automation.scan-interval-ms:1000}") long interval) {
        return event -> { if (enabled) dispatcher.getObject().start(interval); };
    }
}
