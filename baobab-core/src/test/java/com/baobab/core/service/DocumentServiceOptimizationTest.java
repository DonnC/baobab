package com.baobab.core.service;

import com.baobab.core.cache.BaobabCacheManager;
import com.baobab.core.cache.CacheScope;
import com.baobab.core.cache.InMemoryBaobabCacheManager;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.DocumentPersistenceAdapter;
import com.baobab.core.persistence.DocumentPersistenceAdapterRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentServiceOptimizationTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldSkipOldDocumentFetchWhenNoHooksNeedItAndTrackingDisabled() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));

        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TASK-{#####}",
                false,
                List.of(new BFieldDefinition(
                        "task-title",
                        "title",
                        "Title",
                        BFieldType.DATA,
                        FieldStorage.PHYSICAL,
                        true,
                        null,
                        true,
                        true)));

        BaobabDB baobabDB = mock(BaobabDB.class);
        BResourceRegistry registry = mock(BResourceRegistry.class);
        TaskService service = new TaskService(baobabDB, registry);
        service.hookManager = new HookManager();
        service.persistenceAdapterRegistry = new DocumentPersistenceAdapterRegistry(List.of());
        service.documentCacheManager = new InMemoryBaobabCacheManager();
        service.objectMapper = new ObjectMapper().findAndRegisterModules();

        when(registry.getRequired("Task")).thenReturn(definition);

        Task incoming = new Task();
        incoming.setName("TASK-00001");
        incoming.setTitle("Approved");

        when(baobabDB.save(definition, incoming)).thenReturn(incoming);

        Task saved = service.save(incoming);

        assertThat(saved).isSameAs(incoming);
        verify(baobabDB, never()).get(Task.class, "TASK-00001");
    }

    @Test
    void shouldUseCustomPersistenceAdapterAndCacheTypedFetches() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));

        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TASK-{#####}",
                false,
                List.of(new BFieldDefinition(
                        "task-title",
                        "title",
                        "Title",
                        BFieldType.DATA,
                        FieldStorage.PHYSICAL,
                        true,
                        null,
                        true,
                        true)));

        BaobabDB baobabDB = mock(BaobabDB.class);
        BResourceRegistry registry = mock(BResourceRegistry.class);
        CustomTaskAdapter adapter = new CustomTaskAdapter();
        TaskService service = new TaskService(baobabDB, registry) {
            @Override
            protected String persistenceAdapterKey() {
                return "mongo-like";
            }
        };
        service.hookManager = new HookManager();
        service.persistenceAdapterRegistry = new DocumentPersistenceAdapterRegistry(List.of(adapter));
        service.documentCacheManager = new InMemoryBaobabCacheManager();
        service.objectMapper = new ObjectMapper().findAndRegisterModules();

        when(registry.getRequired("Task")).thenReturn(definition);

        Task task = new Task();
        task.setName("TASK-00003");
        task.setTitle("Adapter-backed");

        Task saved = service.save(task);
        Optional<Task> first = service.getDocument("Task", "TASK-00003");
        Optional<Task> second = service.getDocument("Task", "TASK-00003");

        assertThat(saved.getTitle()).isEqualTo("Adapter-backed");
        assertThat(adapter.saved.get()).isTrue();
        assertThat(first).isPresent();
        assertThat(second).isPresent();
        assertThat(first.orElseThrow()).isNotSameAs(second.orElseThrow());
        assertThat(first.orElseThrow().getTitle()).isEqualTo("Adapter-backed");
        assertThat(adapter.fetchCount.get()).isEqualTo(1);
        verify(baobabDB, never()).save(definition, task);
    }

    @Test
    void shouldAllowLookupByUuidWhenNameLookupMisses() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));

        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TASK-{#####}",
                false,
                List.of(new BFieldDefinition(
                        "task-title",
                        "title",
                        "Title",
                        BFieldType.DATA,
                        FieldStorage.PHYSICAL,
                        true,
                        null,
                        true,
                        true)));

        BaobabDB baobabDB = mock(BaobabDB.class);
        BResourceRegistry registry = mock(BResourceRegistry.class);
        java.util.UUID documentId = java.util.UUID.fromString("11111111-1111-1111-1111-111111111111");

        Task task = new Task();
        task.setId(documentId);
        task.setName("TASK-00009");
        task.setTitle("Found by id");

        TaskService service = new TaskService(baobabDB, registry);
        service.hookManager = new HookManager();
        service.persistenceAdapterRegistry = new DocumentPersistenceAdapterRegistry(List.of());
        service.documentCacheManager = new InMemoryBaobabCacheManager();
        service.objectMapper = new ObjectMapper().findAndRegisterModules();

        when(registry.getRequired("Task")).thenReturn(definition);
        when(baobabDB.get(Task.class, documentId.toString())).thenReturn(null);
        when(baobabDB.getById(Task.class, documentId)).thenReturn(task);

        Optional<Task> loaded = service.getDocument("Task", documentId.toString());

        assertThat(loaded).isPresent();
        assertThat(loaded.orElseThrow().getName()).isEqualTo("TASK-00009");
    }

    private static class TaskService extends DocumentService<Task> {

        private TaskService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
            super(baobabDB, resourceRegistry, Task.class);
        }
    }

    private static final class Task extends BaobabDocument {
        private String title;

        public String getTitle() {
            return title;
        }

        public void setTitle(String title) {
            this.title = title;
        }
    }

    private static final class CustomTaskAdapter implements DocumentPersistenceAdapter {
        private final java.util.concurrent.atomic.AtomicInteger fetchCount = new java.util.concurrent.atomic.AtomicInteger();
        private final AtomicBoolean saved = new AtomicBoolean();

        @Override
        public String key() {
            return "mongo-like";
        }

        @Override
        public <T extends BaobabDocument> T save(BResourceDefinition definition, Class<T> documentClass, T document) {
            saved.set(true);
            return document;
        }

        @Override
        public <T extends BaobabDocument> Optional<T> getDocument(
                BResourceDefinition definition,
                Class<T> documentClass,
                String name) {
            fetchCount.incrementAndGet();
            Task task = new Task();
            task.setName(name);
            task.setTitle("Adapter-backed");
            return Optional.of(documentClass.cast(task));
        }

        @Override
        public <T extends BaobabDocument> Optional<T> findById(
                BResourceDefinition definition,
                Class<T> documentClass,
                java.util.UUID id) {
            return Optional.empty();
        }

        @Override
        public <T extends BaobabDocument> List<T> getList(
                BResourceDefinition definition,
                Class<T> documentClass,
                List<FilterCriterion> filters,
                int limit,
                int offset) {
            return List.of();
        }

        @Override
        public void delete(BResourceDefinition definition, Class<? extends BaobabDocument> documentClass, String name) {
        }
    }
}
