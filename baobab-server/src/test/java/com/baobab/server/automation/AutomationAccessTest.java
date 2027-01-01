package com.baobab.server.automation;

import static org.mockito.Mockito.mock;
import com.baobab.core.document.BaobabDocument;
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
    AutomationWorkController work;
    AutomationDocuments.RunAdapter runs;
    AutomationEngine engine;
    AutomationDefinition definition;
    @BeforeEach void setup() {
        var mapper = JsonMapper.builderWithJackson2Defaults().build();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
        var store = new JdbcAutomationStore(jdbc, mapper);
        engine = new AutomationEngine(store, mapper, Clock.systemUTC());
        definition = new AutomationDefinition("sample", "1", "lookup", Map.of("lookup", new AutomationDefinition.Node("lookup@1", Map.of("FOUND", "done"))), Set.of("done"));
        var beans = new StaticListableBeanFactory(Map.of("definition", definition,
            "grant", new AutomationWorkerGrant("tenant-a", "worker", Set.of("lookup@1"))));
        controller = new AutomationController(engine, store, beans.getBeanProvider(AutomationDefinition.class), mapper);
        var monitoring = new AutomationMonitoring(store, jdbc, mapper, beans.getBeanProvider(AutomationDefinition.class),
            beans.getBeanProvider(AutomationWorkerGrant.class), beans.getBeanProvider(AutomationStep.class));
        work = new AutomationWorkController(engine, store, beans.getBeanProvider(AutomationWorkerGrant.class), monitoring, mock(AutomationEvidence.class));
        runs = new AutomationDocuments.RunAdapter(store, mapper);
        identity("operator", "tenant-a", Set.of("System Manager"));
    }
    @AfterEach void clear() { TenantContext.clear(); }
    private void identity(String user, String tenant, Set<String> roles) { TenantContext.setCurrent(new TenantExecution(tenant, user, roles, false)); }
    @Test void ordinaryUserCannotSubmitOrReadManagementState() {
        identity("ordinary", "tenant-a", Set.of());
        assertThatThrownBy(() -> controller.command("any", new AutomationController.Command("stop", null, null, null, null, null, null, null, null, null, null)))
            .isInstanceOf(BaobabPermissionDeniedException.class);
    }
    @Test void grantsDoNotCrossTenantsOrAllowOtherImplementations() {
        var run = engine.submit(definition, "instance", Map.of());
        identity("worker", "tenant-b", Set.of());
        assertThatThrownBy(() -> work.take(take("lookup@1", run.id))).isInstanceOf(BaobabPermissionDeniedException.class);
        identity("worker", "tenant-a", Set.of());
        assertThatThrownBy(() -> work.take(take("create@1", run.id))).isInstanceOf(BaobabPermissionDeniedException.class);
    }
    @Test void workerCanOnlyReportItsOwnAssignmentAndCannotReadTheManagementSnapshot() {
        var run = engine.submit(definition, "instance", Map.of());
        identity("worker", "tenant-a", Set.of());
        var claimed = work.take(take("lookup@1", run.id));
        var a = (AutomationRun.Assignment) claimed.get("assignment");
        // Reading runs goes through the document API, which needs read on Automation Run; a worker has none.
        assertThat(AutomationAuthorization.reads()).isFalse();
        identity("other-worker", "tenant-a", Set.of());
        assertThatThrownBy(() -> work.report(a.id(), result()))
            .isInstanceOf(BaobabPermissionDeniedException.class);
        identity("worker", "tenant-a", Set.of());
        var receipt = (AutomationWorkController.Receipt) work.report(a.id(), result());
        assertThat(receipt.state()).isEqualTo("COMPLETED");
    }
    @Test void viewerReceivesNoRejectedOrLateSensitivePayloads() {
        var run = engine.submit(definition, "private-result", Map.of("private", "input"));
        var assignment = engine.claim(run.id, "worker", "p", "lookup@1", 30);
        engine.result(run.id, assignment.id(), "worker", "p", "unmapped", StepResult.completed("UNDECLARED", Map.of("customer", "private-reference")));
        assertThat(engine.get(run.id).rejectedResult.output()).containsKey("customer");
        identity("viewer", "tenant-a", Set.of("Automation Viewer"));
        var visible = runs.getDocument(null, BaobabDocument.class, run.id).orElseThrow().getData();
        assertThat(visible).doesNotContainKeys("input", "outputs", "data", "checkpoint", "evidence");
        assertThat(visible.toString()).doesNotContain("private-reference");
        assertThatThrownBy(() -> controller.command(run.id, new AutomationController.Command("stop", null, null, null, null, null, null, null, null, null, null)))
            .isInstanceOf(BaobabPermissionDeniedException.class);
    }
    private static AutomationWorkController.Take take(String implementation, String runId) {
        return new AutomationWorkController.Take(implementation, runId, "p", 30, null, null, null);
    }
    private static AutomationWorkController.Report result() {
        return new AutomationWorkController.Report("result", "p", "result", null, null, StepResult.completed("FOUND", Map.of()), null, null, null, null, null, null, null);
    }
}
