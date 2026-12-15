import com.baobab.core.automation.*;
import com.baobab.core.security.*;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Clock;
import java.util.*;

public class ScaffoldContextCheck {
    public static void main(String[] configurations) throws Exception {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("fixture", Map.of("baobab.automation.enabled", "true")));
            for (String name : configurations) context.register(Class.forName(name));
            context.refresh();
            var definitions = context.getBeansOfType(AutomationDefinition.class);
            if (definitions.size() != 2 || context.getBeansOfType(AutomationStep.class).size() != 2
                || !context.getBeansOfType(AutomationWorkerGrant.class).isEmpty())
                throw new AssertionError("Generated apps did not register independently");
            var mapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();
            var store = new JdbcAutomationStore(new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:scaffold;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "")), mapper);
            var engine = new AutomationEngine(store, mapper, Clock.systemUTC());
            var executor = new NativeAutomationExecutor(engine, List.copyOf(context.getBeansOfType(AutomationStep.class).values()), List.of());
            TenantContext.setCurrent(new TenantExecution("default", "scaffold-check", Set.of(), false));
            try {
                var definition = definitions.values().stream().filter(d -> d.name().equals("compile-java")).findFirst().orElseThrow();
                var run = engine.submit(definition, "scaffold", Map.of());
                if (executor.execute(run.id).state != AutomationRun.State.COMPLETED) throw new AssertionError("Generated Java handler did not complete");
            } finally { TenantContext.clear(); }
            System.out.println("Two generated native apps wired together; Java workflow completed");
        }
    }
}
