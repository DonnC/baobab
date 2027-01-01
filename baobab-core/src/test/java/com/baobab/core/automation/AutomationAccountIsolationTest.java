package com.baobab.core.automation;

import com.baobab.core.security.*;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class AutomationAccountIsolationTest {
    @Test void sameWorkflowRunsWithDifferentAccountsKeepPrivateSessionsWhileTheSameAccountIsExclusive() {
        TenantContext.setCurrent(new TenantExecution("tenant-a","operator",Set.of(),false));
        try {
            var mapper=JsonMapper.builderWithJackson2Defaults().build();
            var engine=new AutomationEngine(new JdbcAutomationStore(new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","")),mapper),mapper,Clock.systemUTC());
            var options=new AutomationDefinition.Options(Set.of(),Set.of(),0,0,"credentialRef");
            var definition=new AutomationDefinition("accounts","1","first",Map.of(
                "first",new AutomationDefinition.Node("accounts.first@1",Map.of("DONE","second"),"cbs",options),
                "second",new AutomationDefinition.Node("accounts.second@1",Map.of("DONE","done"),"cbs",options)),Set.of("done"));
            var acquired=new AtomicInteger(); var released=new AtomicInteger();
            Map<String,Object> seen=new HashMap<>();
            var provider=new AutomationResourceProvider() {
                public String key(){return "cbs";}
                public Object acquire(){throw new AssertionError("A run context is required");}
                public Object acquire(AutomationStepContext ctx){acquired.incrementAndGet();return new HashMap<>(Map.of("credentialRef",ctx.input().get("credentialRef")));}
                public void ensureValid(Object session){}
                public void release(Object session){released.incrementAndGet();}
            };
            List<AutomationStep> steps=new ArrayList<>();
            for (String node:List.of("first","second")) steps.add(new AutomationStep() {
                public String implementation(){return "accounts."+node+"@1";}
                public StepResult execute(AutomationStepContext ctx){
                    assertEquals(ctx.input().get("credentialRef"),((Map<?,?>)ctx.resource()).get("credentialRef"));
                    if (node.equals("first")) seen.put(ctx.runId(),ctx.resource());
                    else assertSame(seen.get(ctx.runId()),ctx.resource());
                    return StepResult.completed("DONE",Map.of());
                }
            });
            var executor=new NativeAutomationExecutor(engine,steps,List.of(provider));
            var a=engine.submit(definition,"A",Map.of("credentialRef","account-a"));
            var b=engine.submit(definition,"B",Map.of("credentialRef","account-b"));
            var same=engine.submit(definition,"A-again",Map.of("credentialRef","account-a"));
            assertEquals("cbs:account-a",executor.execute(a.id).resource);
            assertEquals("cbs:account-b",executor.execute(b.id).resource);
            assertNotSame(seen.get(a.id),seen.get(b.id));
            assertThrows(IllegalStateException.class,()->executor.execute(same.id));
            assertEquals(AutomationRun.State.COMPLETED,executor.execute(a.id).state);
            assertEquals(AutomationRun.State.COMPLETED,executor.execute(b.id).state);
            executor.execute(same.id);
            assertEquals(AutomationRun.State.COMPLETED,executor.execute(same.id).state);
            assertEquals(3,acquired.get()); assertEquals(3,released.get());
            assertThrows(AutomationValidationException.class,()->engine.submit(definition,"invalid",Map.of("credentialRef","password / not-an-opaque-ref")));
        } finally {TenantContext.clear();}
    }
}
