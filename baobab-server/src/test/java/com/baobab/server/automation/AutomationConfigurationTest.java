package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.security.*;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class AutomationConfigurationTest {
    ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(AutomationConfiguration.class, AutomationController.class)
            .withBean(ObjectMapper.class, () -> JsonMapper.builderWithJackson2Defaults().build())
            .withBean(JdbcTemplate.class, () -> new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "")));
    }
    @Test void disabledByDefaultWithoutCreatingEngineTables() {
        runner().run(context -> {
            assertThat(context).doesNotHaveBean(AutomationEngine.class).doesNotHaveBean(AutomationController.class);
            assertThat(context.getBean(JdbcTemplate.class).queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_name='BAOBAB_AUTOMATION_RUN'", Integer.class)).isZero();
        });
    }
    @Test void discoversLateRegisteredAppStepsBeforeLazyExecutorInitialization() {
        runner().withPropertyValues("baobab.automation.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(AutomationEngine.class).hasSingleBean(AutomationController.class);
            var appStep = new AutomationStep() {
                public String implementation() { return "app.verify@1"; }
                public StepResult execute(AutomationStepContext input) { return StepResult.completed("DONE", Map.of()); }
            };
            context.getBeanFactory().registerSingleton("appStep", appStep);
            TenantContext.setCurrent(new TenantExecution("tenant-a", "operator", Set.of(), false));
            try {
                var engine = context.getBean(AutomationEngine.class);
                var run = engine.submit(new AutomationDefinition("app", "1", "verify", Map.of(
                    "verify", new AutomationDefinition.Node(appStep.implementation(), Map.of("DONE", "done"))), Set.of("done")), "one", Map.of());
                assertThat(context.getBean(NativeAutomationExecutor.class).execute(run.id).state).isEqualTo(AutomationRun.State.COMPLETED);
            } finally { TenantContext.clear(); }
        });
    }
}
