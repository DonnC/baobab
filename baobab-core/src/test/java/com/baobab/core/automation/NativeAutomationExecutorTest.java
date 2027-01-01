package com.baobab.core.automation;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class NativeAutomationExecutorTest {
    @Test void classifiesExpectedAutomationFailuresWithoutPretendingUnexpectedEffectsAreSafe() {
        TenantContext.setCurrent(new TenantExecution("tenant-a","alice",Set.of(),false));
        try {
            var mapper=JsonMapper.builderWithJackson2Defaults().build();
            var store=new JdbcAutomationStore(new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","")),mapper);
            var engine=new AutomationEngine(store,mapper,Clock.systemUTC());
            List<AutomationStep> handlers=new ArrayList<>();
            for (String mode:List.of("validation","unknown","framework")) handlers.add(new AutomationStep() {
                public String implementation(){return "typed."+mode+"@1";}
                public StepResult execute(AutomationStepContext context){
                    if (mode.equals("validation")) throw new AutomationValidationException("INVALID_CUSTOMER","Known before external effects");
                    if (mode.equals("framework")) throw new BaobabValidationException("Could have happened after an external action");
                    throw new RuntimeException("Unexpected target failure");
                }
            });
            var executor=new NativeAutomationExecutor(engine,handlers,List.of());
            for (var handler:handlers) {
                var definition=new AutomationDefinition(handler.implementation().replace('@','-'),"1","run",Map.of(
                    "run",new AutomationDefinition.Node(handler.implementation(),Map.of("DONE","done"))),Set.of("done"));
                var run=engine.submit(definition,"test",Map.of());
                var after=executor.execute(run.id);
                assertThat(after.state).isEqualTo(handler.implementation().contains("validation")?AutomationRun.State.BLOCKED:AutomationRun.State.RECONCILING);
            }
        } finally {TenantContext.clear();}
    }
    @Test void reusesSessionAcrossAppHandlersAndReleasesBeforeCompletion() { exercise(false); }
    @Test void pauseBetweenStepsReleasesSessionBeforeResume() { exercise(true); }
    private void exercise(boolean pause) {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of(), false));
        try {
            var mapper = JsonMapper.builderWithJackson2Defaults().build();
            var store = new JdbcAutomationStore(new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "")), mapper);
            store.registerResource("practice-identity");
            var engine = new AutomationEngine(store, mapper, Clock.systemUTC());
            var acquired = new AtomicInteger(); var released = new AtomicInteger(); var used = new ArrayList<Object>();
            var provider = new AutomationResourceProvider() {
                public String key() { return "practice-identity"; }
                public Object acquire() { acquired.incrementAndGet(); return new Object(); }
                public void ensureValid(Object session) { assertThat(session).isNotNull(); }
                public void release(Object session) { released.incrementAndGet(); }
            };
            var first = step("shared.lookup@1", "NOT_FOUND", used);
            var second = step("accounts.create@1", "CREATED", used);
            var executor = new NativeAutomationExecutor(engine, List.of(first, second), List.of(provider));
            var definition = new AutomationDefinition("practice", "1", "lookup", Map.of(
                "lookup", new AutomationDefinition.Node(first.implementation(), Map.of("NOT_FOUND", "create"), provider.key()),
                "create", new AutomationDefinition.Node(second.implementation(), Map.of("CREATED", "done"), provider.key())), Set.of("done"));
            var run = engine.submit(definition, "one", Map.of());
            assertThat(executor.execute(run.id).state).isEqualTo(AutomationRun.State.READY);
            assertThat(released.get()).isZero();
            if (pause) {
                assertThat(engine.control(run.id, AutomationRun.Control.PAUSE).state).isEqualTo(AutomationRun.State.QUIESCING);
                assertThat(executor.execute(run.id).state).isEqualTo(AutomationRun.State.PAUSED);
                assertThat(released.get()).isOne();
                engine.control(run.id, AutomationRun.Control.RUN);
            }
            assertThat(executor.execute(run.id).state).isEqualTo(AutomationRun.State.COMPLETED);
            assertThat(acquired.get()).isEqualTo(pause ? 2 : 1);
            assertThat(released.get()).isEqualTo(pause ? 2 : 1);
            if (!pause) assertThat(used.get(0)).isSameAs(used.get(1));
        } finally { TenantContext.clear(); }
    }
    private AutomationStep step(String id, String outcome, List<Object> used) {
        return new AutomationStep() {
            public String implementation() { return id; }
            public StepResult execute(AutomationStepContext context) { context.checkControl(); used.add(context.resource()); return StepResult.completed(outcome, Map.of()); }
        };
    }
}
