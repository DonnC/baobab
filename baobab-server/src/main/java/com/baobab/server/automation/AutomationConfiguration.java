package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.fasterxml.jackson.databind.ObjectMapper;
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
            ObjectProvider<com.baobab.core.service.BaobabExceptionLogger> exceptionLoggers,
            @org.springframework.beans.factory.annotation.Value("${baobab.automation.environments:}") String environments) {
        var resources = providers.orderedStream().toList();
        resources.forEach(provider -> store.registerResource(provider.key()));
        return new NativeAutomationExecutor(engine, handlers.orderedStream().toList(), resources,
            java.util.Arrays.stream(environments.split(",")).map(String::trim).filter(s -> !s.isEmpty()).collect(java.util.stream.Collectors.toSet()))
            .onFailure((context,failure)->{
                var logger=exceptionLoggers.getIfAvailable();
                if (logger!=null) logger.logAsync(com.baobab.core.service.BaobabExceptionLogger.ExceptionLogCommand.builder("Automation step failed")
                    .source("automation").errorCode(failure instanceof AutomationException expected?expected.code():"HANDLER_EXCEPTION")
                    .throwable(failure).referenceType("AutomationRun").referenceId(java.util.UUID.fromString(context.runId()))
                    .snapshot(java.util.Map.of("operationKey",context.operationKey())).build());
            });
    }
    @Bean(destroyMethod = "close") @Lazy AutomationDispatcher automationDispatcher(JdbcAutomationStore store, AutomationEngine engine,
            NativeAutomationExecutor executor, ObjectProvider<AutomationDelivery> destinations,
            ObjectProvider<AutomationSchedule> schedules, ObjectProvider<AutomationTriggers> automationTriggers,
            @org.springframework.beans.factory.annotation.Value("${baobab.bootstrap.workspaceRoot:${baobab.bootstrap.workspace-root:}}") String workspaceRoot,
            @org.springframework.beans.factory.annotation.Value("${baobab.automation.concurrency:4}") int concurrency) {
        var dispatcher = new AutomationDispatcher(store, engine, executor, destinations.orderedStream().toList(), concurrency);
        dispatcher.executionAllowed(() -> !com.baobab.core.utils.BaobabUpgradeMaintenance.isActive(java.nio.file.Path.of(workspaceRoot)));
        var timed = new AutomationSchedules(store, engine, schedules.orderedStream().toList(), Clock.systemUTC());
        dispatcher.beforeScan(() -> {
            timed.tick();
            var triggers = automationTriggers.getIfAvailable();
            if (triggers != null) triggers.tick();
        });
        return dispatcher;
    }
    @Bean org.springframework.context.ApplicationListener<org.springframework.boot.context.event.ApplicationReadyEvent> automationStarter(
            ObjectProvider<AutomationDispatcher> dispatcher,
            @org.springframework.beans.factory.annotation.Value("${baobab.automation.dispatch-enabled:true}") boolean enabled,
            @org.springframework.beans.factory.annotation.Value("${baobab.automation.scan-interval-ms:1000}") long interval) {
        return event -> { if (enabled) dispatcher.getObject().start(interval); };
    }
}
