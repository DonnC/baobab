package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.*;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.server.files.BaobabFileService;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Clock;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AutomationEvidenceTest {
    AutomationEvidenceController controller; AutomationEngine engine; AutomationRun run; AutomationRun.Assignment assignment;
    BaobabExceptionLogger logger; BaobabFileService files;
    @BeforeEach void setup() {
        var mapper=JsonMapper.builderWithJackson2Defaults().build();
        var store=new JdbcAutomationStore(new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","")),mapper);
        engine=new AutomationEngine(store,mapper,Clock.systemUTC()); logger=mock(BaobabExceptionLogger.class); files=mock(BaobabFileService.class);
        var beans=new StaticListableBeanFactory(Map.of("grant",new AutomationWorkerGrant("a","worker",Set.of("bot@1"))));
        controller=new AutomationEvidenceController(engine,store,beans.getBeanProvider(AutomationWorkerGrant.class),logger,files);
        TenantContext.setCurrent(new TenantExecution("a","worker",Set.of(),false));
        run=engine.submit(new AutomationDefinition("bot","1","one",Map.of("one",new AutomationDefinition.Node("bot@1",Map.of("DONE","done"))),Set.of("done")),"case",Map.of());
        assignment=engine.claim(run.id,"worker","process","bot@1",300);
    }
    @AfterEach void clear() { TenantContext.clear(); }
    AutomationEvidenceController.EvidenceRequest message(String id,String incarnation,String file) {
        return new AutomationEvidenceController.EvidenceRequest(assignment.id(),incarnation,id,"Synthetic test",file,"Synthetic failure","ValueError","trace");
    }
    @Test void exceptionUsesAsyncLoggerWithLinkedStableIdentityAndReplayDoesNotDuplicate() {
        var request=message("message","process",null); var entry=controller.exception(run.id,request);
        assertThat(controller.exception(run.id,request)).isEqualTo(entry);
        verify(logger,times(1)).logAsync(argThat(command -> command.entryId().toString().equals(entry.reference()) && command.referenceId().toString().equals(run.id)));
        assertThat(engine.get(run.id).evidence).hasSize(1);
        assertThatThrownBy(() -> controller.exception(run.id,message("second","wrong",null))).isInstanceOf(IllegalStateException.class);
    }
    @Test void filesMustBePrivateAndOwnedAndOtherTenantsCannotAttach() {
        String file=UUID.randomUUID().toString();
        when(files.access(UUID.fromString(file))).thenReturn(new BaobabFileService.FileAccess("File",null,"other",true));
        assertThatThrownBy(() -> controller.artifact(run.id,message("file","process",file))).isInstanceOf(BaobabPermissionDeniedException.class);
        when(files.access(UUID.fromString(file))).thenReturn(new BaobabFileService.FileAccess("File",null,"worker",true));
        assertThat(controller.artifact(run.id,message("file","process",file)).reference()).isEqualTo(file);
        TenantContext.setCurrent(new TenantExecution("b","worker",Set.of(),false));
        assertThatThrownBy(() -> controller.artifact(run.id,message("other","process",file))).isInstanceOf(IllegalArgumentException.class);
    }
}
