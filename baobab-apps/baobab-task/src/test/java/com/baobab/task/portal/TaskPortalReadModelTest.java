package com.baobab.task.portal;

import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.ListQueryPlan;
import com.baobab.core.security.*;
import org.junit.jupiter.api.*;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.LocalDate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TaskPortalReadModelTest {
    private TaskPortalReadModel model;
    private JdbcTemplate jdbc;
    private BaobabReadableRecords readable;
    private BaobabReadableRecords.Readable tasks;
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
        this.jdbc = jdbc;
        var db = mock(BaobabDB.class);
        when(db.table(anyString())).thenAnswer(call -> "tab" + call.getArgument(0));
        readable = mock(BaobabReadableRecords.class);
        tasks = records("Task");
        records("Project");
        model = new TaskPortalReadModel(JdbcClient.create(jdbc), db, readable);
        TenantContext.setCurrent(new TenantExecution("alpha", "tester", Set.of(), false));
    }
    /** Everything in the tenant is within reach; ReadableRecordsIntegrationTest covers the real access rules. */
    private BaobabReadableRecords.Readable records(String type) {
        var records = mock(BaobabReadableRecords.Readable.class);
        when(records.ids()).thenAnswer(call -> new ListQueryPlan("SELECT id FROM tab" + type + " WHERE tenant_id = ?", List.of("alpha")));
        when(records.hiddenFields()).thenReturn(Set.of());
        when(records.load(anyCollection())).thenAnswer(call -> {
            Map<UUID, Map<String, Object>> rows = new LinkedHashMap<>();
            for (UUID id : call.<Collection<UUID>>getArgument(0)) rows.put(id, jdbc.queryForMap("SELECT * FROM tab" + type + " WHERE id = ?", id));
            return rows;
        });
        when(readable.of(type)).thenReturn(records);
        return records;
    }
    private void insert(JdbcTemplate jdbc, String subject, String status, LocalDate due, UUID project, String tenant) {
        jdbc.update("INSERT INTO tabTask VALUES (?, ?, ?, ?, 'High', ?, ?, ?, CURRENT_TIMESTAMP)", UUID.randomUUID(), subject, subject, status, due, project, tenant);
    }
    @AfterEach void cleanup() { TenantContext.clear(); }
    @Test void totalsAreTenantScopedAndExcludeCompletedFromOverdue() {
        var result = model.overview("test");
        assertThat(result.total()).isEqualTo(3);
        assertThat(result.active()).isEqualTo(2L);
        assertThat(result.done()).isEqualTo(1L);
        assertThat(result.blocked()).isEqualTo(1L);
        assertThat(result.overdue()).isEqualTo(1L);
        assertThat(result.projects()).isEqualTo(1);
    }
    @Test void filtersAndPagesAreCountedOnServer() {
        var result = model.tasks(new TaskQuery("", "", "", null, 1, 1));
        assertThat(result.total()).isEqualTo(3);
        assertThat(result.items()).hasSize(1);
        assertThat(model.tasks(new TaskQuery("", "Blocked", "High", null, 25, 0)).total()).isEqualTo(1);
    }
    @Test void searchTreatsPercentLiterallyRatherThanAsWildcard() {
        var result = model.tasks(new TaskQuery("100%", "", "", null, 25, 0));
        assertThat(result.total()).isEqualTo(1);
        assertThat(result.items().get(0).projectName()).isEqualTo("Customer onboarding");
    }
    @Test void neverCountsFiltersOrSearchesByAHiddenField() {
        when(tasks.hiddenFields()).thenReturn(Set.of("status", "subject"));
        var result = model.overview("test");
        assertThat(result.total()).isEqualTo(3);
        assertThat(result.done()).isNull();
        assertThat(result.active()).isNull();
        assertThat(result.overdue()).isNull();
        assertThatThrownBy(() -> model.tasks(new TaskQuery("", "Blocked", "", null, 25, 0))).isInstanceOf(BaobabValidationException.class);
        assertThat(model.tasks(new TaskQuery("", "", "", null, 25, 0)).total()).isEqualTo(3);
        when(tasks.hiddenFields()).thenReturn(Set.of("subject", "name"));
        assertThatThrownBy(() -> model.tasks(new TaskQuery("Review", "", "", null, 25, 0))).isInstanceOf(BaobabValidationException.class);
    }
    @Test void refusesUnboundedPages() {
        assertThatThrownBy(() -> model.tasks(new TaskQuery("", "", "", null, 1000, 0))).isInstanceOf(BaobabValidationException.class);
    }
    @Test void refusesProjectDataWithoutProjectReadPermission() {
        when(readable.of("Project")).thenThrow(new BaobabPermissionDeniedException("Not permitted to read Project"));
        assertThatThrownBy(() -> model.overview("test")).isInstanceOf(BaobabPermissionDeniedException.class);
        assertThatThrownBy(() -> model.tasks(new TaskQuery("", "", "", null, 25, 0))).isInstanceOf(BaobabPermissionDeniedException.class);
    }
}
