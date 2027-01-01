package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.*;
import java.time.Instant;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Clock;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

@ExtendWith(AutomationRoles.class)
class AutomationMonitoringTest {
    JdbcTemplate jdbc; JdbcAutomationStore store; AutomationEngine engine; AutomationMonitoring monitor; AutomationDefinition workflow;
    @BeforeEach void setup() {
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa",""));
        var mapper=JsonMapper.builderWithJackson2Defaults().build(); store=new JdbcAutomationStore(jdbc,mapper); engine=new AutomationEngine(store,mapper,Clock.systemUTC());
        workflow=new AutomationDefinition("bot","1","one",Map.of("one",new AutomationDefinition.Node("py@1",Map.of("DONE","done"))),Set.of("done"));
        var beans=new StaticListableBeanFactory(Map.of("workflow",workflow,"grant",new AutomationWorkerGrant("a","bot-worker",Set.of("py@1"),"python")));
        monitor=new AutomationMonitoring(store,jdbc,mapper,beans.getBeanProvider(AutomationDefinition.class),beans.getBeanProvider(AutomationWorkerGrant.class),beans.getBeanProvider(AutomationStep.class));
        identity("operator","a",Set.of("Developer"));
    }
    void identity(String user,String tenant,Set<String> roles) { TenantContext.setCurrent(new TenantExecution(tenant,user,roles,false)); }
    @AfterEach void clear() { TenantContext.clear(); }
    @Test void aggregatesWholeTenantNotOnlyThePageAndSupportsServerFilters() {
        for(int i=0;i<55;i++) engine.submit(workflow,"case-"+i,Map.of());
        var run=engine.submit(workflow,"paused",Map.of()); engine.control(run.id,AutomationRun.Control.PAUSE);
        identity("other","b",Set.of("Developer")); engine.submit(workflow,"other-tenant",Map.of());
        identity("operator","a",Set.of("Developer"));
        assertThat(monitor.overview().total()).isEqualTo(56); assertThat(monitor.overview().states().get("PAUSED")).isEqualTo(1L);
        assertThat(monitor.overview().bots().get(0).runtime()).isEqualTo("python");
        assertThat(store.list("a",50,0)).hasSize(50);
        assertThat(store.list("a",50,0,"PAUSED","bot")).singleElement().satisfies(r -> assertThat(r.instanceKey).isEqualTo("paused"));
        assertThatThrownBy(() -> store.list("a",50,0,"sql injection",null)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void onlyGrantedWorkerCanAnnounceAndOnlineIsActualRecentHeartbeat() {
        assertThatThrownBy(() -> monitor.presence(new AutomationMonitoring.Presence("process","Bot",Set.of("py@1")))).isInstanceOf(BaobabPermissionDeniedException.class);
        identity("bot-worker","a",Set.of()); monitor.presence(new AutomationMonitoring.Presence("process","Bot",Set.of("py@1")));
        identity("viewer","a",Set.of("Automation Viewer"));
        assertThat(monitor.overview().workers()).singleElement().satisfies(w -> { assertThat(w.online()).isTrue(); assertThat(w.runtime()).isEqualTo("python"); });
        jdbc.update("UPDATE baobab_automation_worker SET last_seen=?",Instant.now().minusSeconds(100).toString());
        assertThat(monitor.overview().workers().get(0).online()).isFalse();
        identity("viewer","b",Set.of("Automation Viewer")); assertThat(monitor.overview().workers()).isEmpty();
        identity("ordinary","a",Set.of()); assertThat(monitor.overview().read()).isFalse(); assertThat(monitor.overview().total()).isZero();
    }
}
