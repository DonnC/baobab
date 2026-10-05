package com.baobab.task.portal;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.security.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.access.AccessDeniedException;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TaskPortalReadModelTest {
    private TaskPortalReadModel model;
    private BaobabSecurityService security;
    @BeforeEach void setup() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:portal_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE tabProject(id UUID, name VARCHAR, project_name VARCHAR, tenant_id VARCHAR)");
        jdbc.execute("CREATE TABLE tabTask(id UUID, name VARCHAR, subject VARCHAR, status VARCHAR, priority VARCHAR, due_date DATE, project UUID, tenant_id VARCHAR, modified_at TIMESTAMP)");
        var project = UUID.randomUUID();
        jdbc.update("INSERT INTO tabProject VALUES (?, 'Project', 'Customer onboarding', 'alpha')", project);
        jdbc.update("INSERT INTO tabProject VALUES (?, 'Private', 'Other tenant secret', 'beta')", UUID.randomUUID());
        insert(jdbc, "Review 100% evidence", "Open", LocalDate.now().minusDays(2), project, "alpha");
        insert(jdbc, "Approve release", "Done", LocalDate.now().minusDays(3), project, "alpha");
        insert(jdbc, "Resolve dependency", "Blocked", LocalDate.now().plusDays(1), project, "alpha");
        insert(jdbc, "Secret task", "Open", LocalDate.now().minusDays(4), project, "beta");
        var registry = mock(BResourceRegistry.class);
        for (var type : new String[]{"Task", "Project"}) {
            var definition = mock(BResourceDefinition.class);
            when(definition.tableName()).thenReturn("tab" + type);
            when(definition.tenantScoped()).thenReturn(true);
            when(registry.getRequired(type)).thenReturn(definition);
        }
        security = mock(BaobabSecurityService.class);
        when(security.hasDocumentReadAccess(anyString())).thenReturn(true);
        model = new TaskPortalReadModel(jdbc, registry, new BaobabListQueryPlanner(BaobabSqlDialect.H2), security);
        TenantContext.setCurrent(new TenantExecution("alpha", "tester", Set.of(), false));
    }
    private void insert(JdbcTemplate jdbc, String subject, String status, LocalDate due, UUID project, String tenant) {
        jdbc.update("INSERT INTO tabTask VALUES (?, ?, ?, ?, 'High', ?, ?, ?, CURRENT_TIMESTAMP)", UUID.randomUUID(), subject, subject, status, due, project, tenant);
    }
    @AfterEach void cleanup() { TenantContext.clear(); }
    @Test void totalsAreTenantScopedAndExcludeCompletedFromOverdue() {
        var result = model.overview();
        assertThat(result.total()).isEqualTo(3);
        assertThat(result.active()).isEqualTo(2);
        assertThat(result.done()).isEqualTo(1);
        assertThat(result.blocked()).isEqualTo(1);
        assertThat(result.overdue()).isEqualTo(1);
        assertThat(result.projects()).isEqualTo(1);
    }
    @Test void filtersAndPagesAreCountedOnServer() {
        var result = model.tasks("", "", "", null, 1, 1);
        assertThat(result.total()).isEqualTo(3);
        assertThat(result.items()).hasSize(1);
        assertThat(model.tasks("", "Blocked", "High", null, 25, 0).total()).isEqualTo(1);
    }
    @Test void searchTreatsPercentLiterallyRatherThanAsWildcard() {
        var result = model.tasks("100%", "", "", null, 25, 0);
        assertThat(result.total()).isEqualTo(1);
        assertThat(result.items().get(0).projectName()).isEqualTo("Customer onboarding");
    }
    @Test void refusesUnboundedPages() {
        assertThatThrownBy(() -> model.tasks("", "", "", null, 1000, 0)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void refusesMissingTenant() {
        TenantContext.clear();
        assertThatThrownBy(model::overview).isInstanceOf(IllegalStateException.class);
    }
    @Test void refusesProjectDataWithoutProjectReadPermission() {
        when(security.hasDocumentReadAccess("Project")).thenReturn(false);
        assertThatThrownBy(model::overview).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> model.tasks("", "", "", null, 25, 0)).isInstanceOf(AccessDeniedException.class);
    }
}
