package com.baobab.task.service;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.task.document.Project;
import com.baobab.task.document.Task;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class TaskProjectServiceTest {

    @Test
    void shouldCreatePrimaryTaskWithSeedSubTasks() {
        RealtimeService realtimeService = mock(RealtimeService.class);
        TaskService service = new TaskService(mock(BaobabDB.class), mock(BResourceRegistry.class), realtimeService) {
            @Override
            public Task save(Task doc) {
                doc.setName("TSK-2026-00091");
                return doc;
            }
        };
        Project project = new Project();
        project.setName("PRJ-2026-001");
        project.setProjectName("Core banking rollout");

        Task task = service.createPrimaryTask(project, "alice");

        assertThat(task.getProject()).isEqualTo("PRJ-2026-001");
        assertThat(task.getSubTaskItems()).hasSize(2);
        assertThat(task.getPendingRelatedDocuments()).hasSize(1);
        verify(realtimeService, never()).publish(any(RealtimeDispatchRequest.class));
    }

    @Test
    void shouldCompleteTaskAndPublishRealtimeUpdate() {
        RealtimeService realtimeService = mock(RealtimeService.class);
        TaskService service = new TaskService(mock(BaobabDB.class), mock(BResourceRegistry.class), realtimeService) {
            @Override
            public Task save(Task doc) {
                return doc;
            }
        };
        Task task = new Task();
        task.setResourceType("Task");
        task.setName("TSK-002");
        task.setSubject("Review chargeback file");
        task.setProject("PRJ-2026-001");

        Task completed = service.complete(task, "s3://ops/chargebacks/evidence.txt");

        assertThat(completed.getStatus()).isEqualTo("Done");
        assertThat(completed.getCompletionArtifactUrl()).isEqualTo("s3://ops/chargebacks/evidence.txt");
        verify(realtimeService).publish(argThat(request -> request.document() == completed
                && "task.completed".equals(request.category())
                && "Task completed".equals(request.title())
                && "Task Review chargeback file was completed.".equals(request.message())
                && "/desk/task/TSK-002".equals(request.actionUrl())
                && "PRJ-2026-001".equals(request.payload().get("project"))
                && "Done".equals(request.payload().get("status"))));
    }

    @Test
    void shouldActivateProjectAndLinkPrimaryTask() {
        Task kickoffTask = new Task();
        kickoffTask.setName("TSK-100");
        kickoffTask.setSubject("Kickoff");
        TaskService taskService = mock(TaskService.class);
        doReturn(kickoffTask).when(taskService).createPrimaryTask(any(Project.class), eq("alice"));
        RealtimeService realtimeService = mock(RealtimeService.class);
        ProjectService service = new ProjectService(mock(BaobabDB.class), mock(BResourceRegistry.class), taskService, realtimeService) {
            @Override
            public Project save(Project doc) {
                doc.setResourceType("Project");
                doc.setName("PRJ-100");
                return doc;
            }
        };
        Project project = new Project();
        project.setProjectName("Digital lending refresh");

        Project activated = service.activate(project, "alice");

        assertThat(activated.getStatus()).isEqualTo("Active");
        assertThat(activated.getTask()).isEqualTo("TSK-100");
        assertThat(activated.getPendingRelatedDocuments()).hasSize(1);
        verify(realtimeService).publish(argThat(request -> request.document() == activated
                && "project.activated".equals(request.category())
                && "Project activated".equals(request.title())
                && "Project Digital lending refresh is now active.".equals(request.message())
                && "/desk/project/PRJ-100".equals(request.actionUrl())
                && "Active".equals(request.payload().get("status"))));
    }
}
