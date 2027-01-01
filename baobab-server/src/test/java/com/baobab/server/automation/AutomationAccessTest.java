package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.security.*;
import com.baobab.core.exception.BaobabPermissionDeniedException;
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
class AutomationAccessTest {
    AutomationController controller;
    AutomationEngine engine;
    AutomationDefinition definition;
    @BeforeEach void setup() {
        var mapper = JsonMapper.builderWithJackson2Defaults().build();
        var store = new JdbcAutomationStore(new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "")), mapper);
        engine = new AutomationEngine(store, mapper, Clock.systemUTC());
        definition = new AutomationDefinition("sample", "1", "lookup", Map.of("lookup", new AutomationDefinition.Node("lookup@1", Map.of("FOUND", "done"))), Set.of("done"));
        var beans = new StaticListableBeanFactory(Map.of("definition", definition,
            "grant", new AutomationWorkerGrant("tenant-a", "worker", Set.of("lookup@1"))));
        controller = new AutomationController(engine, store, beans.getBeanProvider(AutomationDefinition.class),
            beans.getBeanProvider(AutomationWorkerGrant.class), JsonMapper.builderWithJackson2Defaults().build());
        identity("operator", "tenant-a", Set.of("System Manager"));
    }
    @AfterEach void clear() { TenantContext.clear(); }
    private void identity(String user, String tenant, Set<String> roles) { TenantContext.setCurrent(new TenantExecution(tenant, user, roles, false)); }
    @Test void ordinaryUserCannotSubmitOrReadManagementState() {
        identity("ordinary", "tenant-a", Set.of());
        assertThatThrownBy(controller::definitions).isInstanceOf(BaobabPermissionDeniedException.class);
    }
    @Test void grantsDoNotCrossTenantsOrAllowOtherImplementations() {
        var run = engine.submit(definition, "instance", Map.of());
        identity("worker", "tenant-b", Set.of());
        assertThatThrownBy(() -> controller.claim(run.id, new AutomationController.Claim("lookup@1", "p", 30))).isInstanceOf(BaobabPermissionDeniedException.class);
        identity("worker", "tenant-a", Set.of());
        assertThatThrownBy(() -> controller.claim(run.id, new AutomationController.Claim("create@1", "p", 30))).isInstanceOf(BaobabPermissionDeniedException.class);
    }
    @Test void workerCanOnlyReportItsOwnAssignmentAndCannotReadTheManagementSnapshot() {
        var run = engine.submit(definition, "instance", Map.of());
        identity("worker", "tenant-a", Set.of());
        var claimed = controller.claim(run.id, new AutomationController.Claim("lookup@1", "p", 30));
        var a = (AutomationRun.Assignment) claimed.get("assignment");
        assertThatThrownBy(() -> controller.read(run.id)).isInstanceOf(BaobabPermissionDeniedException.class);
        identity("other-worker", "tenant-a", Set.of());
        assertThatThrownBy(() -> controller.result(run.id, new AutomationController.Result(a.id(), "p", "result", StepResult.completed("FOUND", Map.of()))))
            .isInstanceOf(BaobabPermissionDeniedException.class);
        identity("worker", "tenant-a", Set.of());
        var receipt = controller.result(run.id, new AutomationController.Result(a.id(), "p", "result", StepResult.completed("FOUND", Map.of())));
        assertThat(receipt.state()).isEqualTo("COMPLETED");
    }
    @Test void viewerReceivesNoRejectedOrLateSensitivePayloads() {
        var run = engine.submit(definition, "private-result", Map.of("private", "input"));
        var assignment = engine.claim(run.id, "worker", "p", "lookup@1", 30);
        engine.result(run.id, assignment.id(), "worker", "p", "unmapped", StepResult.completed("UNDECLARED", Map.of("customer", "private-reference")));
        assertThat(engine.get(run.id).rejectedResult.output()).containsKey("customer");
        identity("viewer", "tenant-a", Set.of("Automation Viewer"));
        var visible = controller.read(run.id);
        assertThat(visible.input).isEmpty(); assertThat(visible.outputs).isEmpty();
        assertThat(visible.rejectedResult).isNull(); assertThat(visible.lateResults).isEmpty();
        assertThatThrownBy(() -> controller.control(run.id, AutomationRun.Control.STOP)).isInstanceOf(BaobabPermissionDeniedException.class);
    }
}
