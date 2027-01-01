package com.baobab.server.automation;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.automation.*;
import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.security.*;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.rpa.AutomationManager;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Clock;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(AutomationRoles.class)
class AutomationCatalogTest {
    private final ObjectMapper mapper=JsonMapper.builderWithJackson2Defaults().build();
    private final DefaultListableBeanFactory beans=new DefaultListableBeanFactory();
    private JdbcTemplate jdbc;
    private AutomationEngine engine;
    private JdbcAutomationStore store;
    private AutomationCatalog catalog;
    private AutomationDefinition definition() {
        return new AutomationDefinition("external-demo","0.1.0","run",Map.of(
            "run",new AutomationDefinition.Node("external-demo.run@0.1.0",Map.of("DONE","done"))),Set.of("done"));
    }
    @BeforeEach void setUp() {
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa",""));
        store=new JdbcAutomationStore(jdbc,mapper);
        engine=new AutomationEngine(store,mapper,Clock.systemUTC());
        catalog=new AutomationCatalog(store,jdbc,mapper,beans.getBeanProvider(AutomationDefinition.class),beans.getBeanProvider(AutomationWorkerGrant.class),beans.getBeanProvider(BaobabCaches.class));
        identity("tenant-a","admin",Set.of("Developer"));
    }
    @AfterEach void clear(){TenantContext.clear();}
    private void identity(String tenant,String user,Set<String> roles){TenantContext.setCurrent(new TenantExecution(tenant,user,roles,false));}

    @Test void externalEnrollmentIsOperatorApprovedDurableAndTenantScoped() {
        var request=new AutomationCatalog.Registration(definition(),"worker","python");
        identity("tenant-a","worker",Set.of());
        assertThrows(BaobabPermissionDeniedException.class,()->catalog.register(request,engine));
        identity("tenant-a","admin",Set.of("Developer"));
        catalog.register(request,engine);
        var restarted=new AutomationCatalog(store,jdbc,mapper,beans.getBeanProvider(AutomationDefinition.class),beans.getBeanProvider(AutomationWorkerGrant.class),beans.getBeanProvider(BaobabCaches.class));
        assertEquals(definition(),restarted.definitions().get(0));
        identity("tenant-a","worker",Set.of());
        assertDoesNotThrow(()->AutomationAuthorization.worker(beans.getBeanProvider(AutomationWorkerGrant.class),restarted,"external-demo.run@0.1.0"));
        assertThrows(BaobabPermissionDeniedException.class,()->AutomationAuthorization.worker(beans.getBeanProvider(AutomationWorkerGrant.class),restarted,"other.run@1"));
        identity("tenant-b","worker",Set.of("Developer"));
        assertTrue(restarted.definitions().isEmpty());
        assertThrows(BaobabPermissionDeniedException.class,()->AutomationAuthorization.worker(beans.getBeanProvider(AutomationWorkerGrant.class),restarted,"external-demo.run@0.1.0"));
    }
    @Test void registrationCannotShadowNativeOrChangePinnedVersion() {
        beans.registerSingleton("native",definition());
        assertThrows(AutomationValidationException.class,()->catalog.register(new AutomationCatalog.Registration(definition(),"worker","java"),engine));
        beans.destroySingleton("native");
        catalog.register(new AutomationCatalog.Registration(definition(),"worker","java"),engine);
        var changed=new AutomationDefinition("external-demo","0.1.0","run",Map.of(
            "run",new AutomationDefinition.Node("changed.run@0.1.0",Map.of("DONE","done"))),Set.of("done"));
        assertThrows(RuntimeException.class,()->catalog.register(new AutomationCatalog.Registration(changed,"worker","java"),engine));
        assertEquals(definition(),catalog.definitions().get(0));
    }
    @Test void anyAuthorizedAppCanManageAnotherBotButDataWritesRequireSafeBoundaryAndRevision() {
        catalog.register(new AutomationCatalog.Registration(definition(),"worker","java"),engine);
        AutomationManager manager=new AutomationManagement(engine,catalog,new AutomationBots(catalog,beans.getBeanProvider(AutomationStep.class),beans.getBeanProvider(BaobabAppRegistry.class),beans.getBeanProvider(BResourceRegistry.class)),mapper,store,null);
        var run=manager.start("external-demo","0.1.0","business-key",Map.of("customer","synthetic"));
        String id=(String)run.get("id");
        assertThrows(AutomationValidationException.class,()->manager.updateData(id,((Number)run.get("revision")).longValue(),Map.of("review",true)));
        var paused=manager.pause(id);
        var updated=manager.updateData(id,((Number)paused.get("revision")).longValue(),Map.of("review",true));
        assertEquals(Map.of("review",true),manager.status(id).data());
        identity("tenant-a","viewer",Set.of("Automation Viewer"));
        // A viewer reads the run as a document without its data.
        var runs=new AutomationDocuments.RunAdapter(store, JsonMapper.builderWithJackson2Defaults().build());
        assertTrue(runs.getDocument(null, BaobabDocument.class, id).orElseThrow().getData().get("data") == null);
        identity("tenant-a","admin",Set.of("Developer"));
        assertThrows(AutomationValidationException.class,()->manager.updateData(id,((Number)paused.get("revision")).longValue(),Map.of()));
        assertEquals("READY",manager.resume(id).get("state"));
        assertEquals("STOPPED",manager.stop(id).get("state"));
        identity("tenant-b","admin",Set.of("Developer"));
        assertThrows(RuntimeException.class,()->manager.get(id));
        identity("tenant-a","worker",Set.of());
        assertThrows(BaobabPermissionDeniedException.class,()->manager.get(id));
    }
}
