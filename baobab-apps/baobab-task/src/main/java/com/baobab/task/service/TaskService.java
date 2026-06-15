package com.baobab.task.service;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.service.DocumentService;
import com.baobab.task.document.Project;
import com.baobab.task.document.SubTaskItem;
import com.baobab.task.document.Task;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class TaskService extends DocumentService<Task> {

    private final RealtimeService realtimeService;

    public TaskService(BaobabDB baobabDB, BResourceRegistry resourceRegistry, RealtimeService realtimeService) {
        super(baobabDB, resourceRegistry, Task.class);
        this.realtimeService = realtimeService;
    }

    public Task createPrimaryTask(Project project, String actor) {
        UUID assignedUserId = parseUuid(actor).orElse(null);
        Task task = new Task();
        task.setSubject(project.getProjectName() + " kickoff and delivery plan");
        task.setProject(project.getId());
        task.setProjectDoc(project);
        task.setStatus("Open");
        task.setPriority("High");
        task.setDescription("Coordinate kickoff, milestones, and execution for " + project.getProjectName() + ".");
        task.setAssignedTo(assignedUserId);
        SubTaskItem kickoffAgenda = new SubTaskItem();
        kickoffAgenda.setTitle("Confirm kickoff agenda");
        kickoffAgenda.setAssignedTo(assignedUserId);
        kickoffAgenda.setStatus("Todo");
        kickoffAgenda.setNotes("Share agenda with stakeholders before kickoff.");
        task.getSubTaskItems().add(kickoffAgenda);

        SubTaskItem milestoneBreakdown = new SubTaskItem();
        milestoneBreakdown.setTitle("Break work into deliverable milestones");
        milestoneBreakdown.setAssignedTo(assignedUserId);
        milestoneBreakdown.setStatus("Todo");
        task.getSubTaskItems().add(milestoneBreakdown);

        task.addComment("Comment", "Task created as the primary execution lane for project " + project.getProjectName() + ".", actor);
        return save(task);
    }

    public Task complete(Task task, String completionArtifactUrl) {
        task.setStatus("Done");
        if (task.getDueDate() == null) {
            task.setDueDate(LocalDate.now());
        }
        task.setCompletionArtifactUrl(completionArtifactUrl);
        Task saved = save(task);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("project", saved.getProject());
        payload.put("status", saved.getStatus());
        realtimeService.publish(RealtimeDispatchRequest.builder()
                .document(saved)
                .category("task.completed")
                .title("Task completed")
                .message("Task " + saved.getSubject() + " was completed.")
                .actionUrl("/desk/task/" + saved.getName())
                .payload(payload)
                .build());
        return saved;
    }

    public Optional<Task> getTaskWorkspace(String key) {
        return getDocument("Task", key);
    }

    private Optional<UUID> parseUuid(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }
}
