package com.baobab.core.service;

import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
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
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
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
        service.documentCaches = new BaobabCaches(new org.springframework.cache.concurrent.ConcurrentMapCacheManager());
        service.objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();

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
    void shouldSkipOldDocumentFetchForNewTrackedDocumentsWithGeneratedIdentity() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));

        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TASK-{#####}",
                true,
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
        service.documentCaches = new BaobabCaches(new org.springframework.cache.concurrent.ConcurrentMapCacheManager());
        service.objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();

        when(registry.getRequired("Task")).thenReturn(definition);

        Task incoming = new Task();
        incoming.setTitle("Fresh tracked document");

        when(baobabDB.save(org.mockito.ArgumentMatchers.eq(definition), org.mockito.ArgumentMatchers.any(BaobabDocument.class)))
                .thenAnswer(invocation -> invocation.getArgument(1));

        Task saved = service.save(incoming);

        assertThat(saved.getTitle()).isEqualTo("Fresh tracked document");
        verify(baobabDB, never()).get(org.mockito.ArgumentMatchers.eq(Task.class), org.mockito.ArgumentMatchers.anyString());
        verify(baobabDB, never()).getById(org.mockito.ArgumentMatchers.eq(Task.class), org.mockito.ArgumentMatchers.any());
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
        service.documentCaches = new BaobabCaches(new org.springframework.cache.concurrent.ConcurrentMapCacheManager());
        service.objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();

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
        assertThat(adapter.fetchCount.get()).isZero(); // Both reads come from the copy cached by the save.
        verify(baobabDB, never()).save(definition, task);
    }

    @Test
    void shouldUseDefinitionLevelPersistenceAdapterForVirtualDocuments() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));

        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TASK-{#####}",
                false,
                false,
                true,
                "mongo-like",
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
        TaskService service = new TaskService(baobabDB, registry);
        service.hookManager = new HookManager();
        service.persistenceAdapterRegistry = new DocumentPersistenceAdapterRegistry(List.of(adapter));
        service.documentCaches = new BaobabCaches(new org.springframework.cache.concurrent.ConcurrentMapCacheManager());
        service.objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();

        when(registry.getRequired("Task")).thenReturn(definition);

        Task task = new Task();
        task.setName("TASK-00007");
        task.setTitle("Virtual adapter-backed");

        Task saved = service.save(task);

        assertThat(saved.getTitle()).isEqualTo("Virtual adapter-backed");
        assertThat(adapter.saved.get()).isTrue();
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
        service.documentCaches = new BaobabCaches(new org.springframework.cache.concurrent.ConcurrentMapCacheManager());
        service.objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();

        when(registry.getRequired("Task")).thenReturn(definition);
        when(baobabDB.get(Task.class, documentId.toString())).thenReturn(null);
        when(baobabDB.getById(Task.class, documentId)).thenReturn(task);

        Optional<Task> loaded = service.getDocument("Task", documentId.toString());

        assertThat(loaded).isPresent();
        assertThat(loaded.orElseThrow().getName()).isEqualTo("TASK-00009");
    }

    @Test
    void shouldDelegateGenericSaveToTypedServiceAndApplyMetadataDefaults() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));

        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TASK-{#####}",
                false,
                List.of(
                        new BFieldDefinition("task-subject", "subject", "Subject",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("task-status", "status", "Status",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, "Open", true, true),
                        new BFieldDefinition("task-priority", "priority", "Priority",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, "Medium", true, true),
                        new BFieldDefinition("task-assigned-to", "assigned_to", "Assigned To",
                                BFieldType.DATA, FieldStorage.JSONB, false, null, false, false)));

        BaobabDB baobabDB = mock(BaobabDB.class);
        BResourceRegistry registry = mock(BResourceRegistry.class);
        DocumentServiceRegistry serviceRegistry = new DocumentServiceRegistry();
        GenericDocumentService genericService = new GenericDocumentService(baobabDB, registry);
        DelegatingTaskService typedTaskService = new DelegatingTaskService(baobabDB, registry);
        ObjectMapper mapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();

        genericService.hookManager = new HookManager();
        genericService.serviceRegistry = serviceRegistry;
        genericService.objectMapper = mapper;
        genericService.persistenceAdapterRegistry = new DocumentPersistenceAdapterRegistry(List.of());

        typedTaskService.hookManager = new HookManager();
        typedTaskService.serviceRegistry = serviceRegistry;
        typedTaskService.objectMapper = mapper;
        typedTaskService.persistenceAdapterRegistry = new DocumentPersistenceAdapterRegistry(List.of());

        serviceRegistry.registerService(BaobabDocument.class, genericService);
        serviceRegistry.registerService(Task.class, typedTaskService);

        when(registry.getRequired("Task")).thenReturn(definition);

        GenericDocument incoming = new GenericDocument();
        incoming.setResourceType("Task");
        incoming.getData().put("subject", "Prepare collections report");
        incoming.getData().put("assigned_to", "manager@example.com");

        when(baobabDB.save(org.mockito.ArgumentMatchers.eq(definition), org.mockito.ArgumentMatchers.any(BaobabDocument.class)))
                .thenAnswer(invocation -> invocation.getArgument(1));

        BaobabDocument saved = genericService.insert("Task", incoming);

        // Generic callers retain the generic representation after typed-service execution.
        assertThat(saved).isInstanceOf(GenericDocument.class);
        var persisted = org.mockito.ArgumentCaptor.forClass(BaobabDocument.class);
        verify(baobabDB).save(eq(definition), persisted.capture());
        assertThat(persisted.getValue()).isInstanceOf(Task.class);
        assertThat(((Task) persisted.getValue()).getTitle()).isEqualTo("Prepare collections report");
        assertThat(saved.getData()).containsEntry("subject", "Prepare collections report")
                .containsEntry("status", "Open").containsEntry("priority", "Medium")
                .containsEntry("assigned_to", "manager@example.com");
        assertThat(saved.getTenantId()).isEqualTo("tenant-a");
    }

    private static class TaskService extends DocumentService<Task> {

        private TaskService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
            super(baobabDB, resourceRegistry, Task.class);
        }
    }

    private static final class DelegatingTaskService extends DocumentService<Task> {

        private DelegatingTaskService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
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
        private String status;
        private String priority;

        public void setSubject(String subject) {
            this.title = subject;
        }

        public String getSubject() {
            return this.title;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }

        public String getPriority() {
            return priority;
        }

        public void setPriority(String priority) {
            this.priority = priority;
        }

        public String getAssignedTo() {
            Object value = getData().get("assigned_to");
            return value == null ? null : value.toString();
        }

        public void setAssignedTo(String assignedTo) {
            if (assignedTo == null) {
                getData().remove("assigned_to");
                return;
            }
            getData().put("assigned_to", assignedTo);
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
