package com.baobab.server.testing;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.*;
import com.baobab.core.persistence.*;
import com.baobab.core.realtime.*;
import com.baobab.core.security.*;
import com.baobab.core.service.GenericDocumentService;
import java.time.LocalDate;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BenchmarkCallsTest {
    private final GenericDocumentService documents = mock(GenericDocumentService.class);
    private final BaobabDB db = mock(BaobabDB.class);
    private final BResourceRegistry registry = mock(BResourceRegistry.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final RealtimeService realtime = mock(RealtimeService.class);
    private final RealtimePublisher publisher = mock(RealtimePublisher.class);
    private BenchmarkCalls calls;

    @BeforeEach void setup() {
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "tester", Set.of("Developer"), false));
        when(registry.getRequired("Project")).thenReturn(new BResourceDefinition(
                "Project", "Project", "testapp", "tabProject", true, "field:project_name", List.of()));
        calls = new BenchmarkCalls(documents, db, registry, jdbc,
                new BaobabListQueryPlanner(BaobabSqlDialect.H2), realtime, publisher);
    }
    @AfterEach void clear() { TenantContext.clear(); }

    @Test void invalidPathsAndBoundsFailBeforeAnyWork() {
        assertThrows(IllegalArgumentException.class, () -> calls.write("sql-from-user", 1));
        assertThrows(IllegalArgumentException.class, () -> calls.write("service", 0));
        assertThrows(IllegalArgumentException.class, () -> calls.write("service", 101));
        verifyNoInteractions(documents, db, jdbc, realtime, publisher);
    }
    @Test void lifecyclePathUsesServiceAndNeverDirectPersistence() {
        assertEquals(2, calls.write("service", 2).units());
        verify(documents, times(2)).insert(eq("Project"), any(BaobabDocument.class));
        verifyNoInteractions(db, jdbc);
    }
    @Test void appendPathIsExplicitAndSuppliesTrustedTenantAndSystemFields() {
        calls.write("db-append", 1);
        verify(db).save(any(), argThat(doc -> "tenant-alpha".equals(doc.getTenantId())
                && doc.getId() != null && doc.getCreatedAt() != null
                && doc.getData().get("start_date") instanceof LocalDate
                && "tester".equals(doc.getOwner()) && doc.getName().startsWith("benchmark-")),
                eq(SaveOptions.appendOnlyInsert()));
        verifyNoInteractions(documents);
    }
    @Test void rawSqlBindsTenantAndNeverRunsLifecycle() {
        calls.write("sql-single", 1);
        var args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(contains("INSERT INTO tabProject"), args.capture());
        assertTrue(Arrays.asList(args.getValue()).contains("tenant-alpha"));
        verifyNoInteractions(documents, db);
    }
    @Test void notificationPathsHaveDifferentEventContracts() {
        calls.write("notify-service", 2);
        verify(realtime, times(2)).publish(argThat(r -> "tenant-alpha".equals(r.tenantId())));
        verifyNoInteractions(publisher, jdbc);
        calls.write("notify-direct", 2);
        verify(publisher, times(2)).publishToTenant(eq("tenant-alpha"), anyString(), any());
    }
    @Test void updatesUseLifecycleOnlyForServicePath() {
        calls.write("service-update", 1);
        verify(documents).insert(eq("Project"), any());
        verify(documents).save(argThat(doc -> "Done".equals(doc.getData().get("status"))));
        verifyNoInteractions(db, jdbc);
    }
    @Test void scalarReadsBindTrustedTenantAndBypassDocumentService() {
        when(jdbc.queryForObject(anyString(), eq(String.class), eq("tenant-alpha"), eq("benchmark-1")))
                .thenReturn("benchmark-1");
        assertEquals("benchmark-1", calls.read("read-sql", "benchmark-1").get("value"));
        verifyNoInteractions(documents, db);
        assertThrows(IllegalArgumentException.class, () -> calls.read("arbitrary-sql", "benchmark-1"));
        assertThrows(IllegalArgumentException.class, () -> calls.read("read-sql", "normal-business-row"));
    }
    @Test void missingTenantFailsClosed() {
        TenantContext.clear();
        assertThrows(IllegalStateException.class, () -> calls.write("sql-single", 1));
        verifyNoInteractions(jdbc);
    }
    @Test void benchmarksAndSqlInstrumentationAreAbsentInNormalProfiles() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles("production");
            context.register(BenchmarkCalls.class, BenchmarkSqlCounters.class);
            context.refresh();
            assertTrue(context.getBeansOfType(BenchmarkCalls.class).isEmpty());
            assertTrue(context.getBeansOfType(BenchmarkSqlCounters.class).isEmpty());
        }
    }
}
