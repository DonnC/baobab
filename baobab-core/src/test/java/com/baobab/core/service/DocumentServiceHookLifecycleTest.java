package com.baobab.core.service;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentServiceHookLifecycleTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldCarryOldDocumentAndSharedStateAcrossSaveHooks() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));

        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TASK-{#####}",
                List.of(
                        new BFieldDefinition("task-title", "title", "Title",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("task-notes", "notes", "Notes",
                                BFieldType.TEXT, FieldStorage.JSONB, false, null, true, true)));

        BaobabDB baobabDB = mock(BaobabDB.class);
        BResourceRegistry registry = mock(BResourceRegistry.class);
        HookManager hookManager = new HookManager();
        TaskService service = new TaskService(baobabDB, registry);
        service.hookManager = hookManager;

        when(registry.getRequired("Task")).thenReturn(definition);

        Task existing = new Task();
        existing.setName("TASK-00001");
        existing.setTitle("Draft");
        existing.getData().put("notes", "old notes");

        Task incoming = new Task();
        incoming.setName("TASK-00001");
        incoming.setTitle("Approved");
        incoming.getData().put("notes", "new notes");

        when(baobabDB.get(Task.class, "TASK-00001")).thenReturn(existing);
        when(baobabDB.save(definition, incoming)).thenReturn(incoming);

        AtomicBoolean afterSaveSawSharedState = new AtomicBoolean();
        AtomicReference<HookContext> beforeSaveContext = new AtomicReference<>();

        hookManager.register("Task", HookEvent.BEFORE_SAVE, (doc, context) -> {
            beforeSaveContext.set(context);
            assertThat(context.hasChanged("title")).isTrue();
            assertThat(context.hasChanged("notes")).isTrue();
            assertThat(context.oldDoc(Task.class)).isNotNull();
            assertThat(context.oldDoc(Task.class).getTitle()).isEqualTo("Draft");
            context.sharedState().put("validated", true);
        });

        hookManager.register("Task", HookEvent.AFTER_SAVE, (doc, context) -> {
            afterSaveSawSharedState.set(Boolean.TRUE.equals(context.sharedState().get("validated")));
            assertThat(context.event()).isEqualTo(HookEvent.AFTER_SAVE);
        });

        Task saved = service.save(incoming);

        assertThat(saved).isSameAs(incoming);
        assertThat(beforeSaveContext.get()).isNotNull();
        assertThat(beforeSaveContext.get().event()).isEqualTo(HookEvent.BEFORE_SAVE);
        assertThat(afterSaveSawSharedState.get()).isTrue();
    }

    private static final class TaskService extends DocumentService<Task> {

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
}
