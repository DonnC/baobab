package com.baobab.task.service;

import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.persistence.Fetch;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.service.DocumentService;
import com.baobab.task.document.Project;
import com.baobab.task.document.Task;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class ProjectService extends DocumentService<Project> {

    private final TaskService taskService;
    private final RealtimeService realtimeService;

    public ProjectService(
            BaobabDB baobabDB,
            BResourceRegistry resourceRegistry,
            TaskService taskService,
            RealtimeService realtimeService) {
        super(baobabDB, resourceRegistry, Project.class);
        this.taskService = taskService;
        this.realtimeService = realtimeService;
    }

    public Project activate(Project project, String actor) {
        project.setStatus("Active");
        if (project.getTask() == null) {
            Task kickoffTask = taskService.createPrimaryTask(project, actor);
            project.setTask(kickoffTask.getId());
            project.setTaskDoc(kickoffTask);
            project.addComment(
                    "Comment",
                    "Primary task " + kickoffTask.getName() + " was linked during project activation.",
                    actor);
        }
        Project saved = save(project);
        realtimeService.publish(RealtimeDispatchRequest.builder()
                .document(saved)
                .category("project.activated")
                .title("Project activated")
                .message("Project " + saved.getProjectName() + " is now active.")
                .actionUrl("/desk/project/" + saved.getName())
                .payload(Map.of("status", saved.getStatus()))
                .build());
        return saved;
    }

    @BaobabMethod
    public Map<String, Object> activateFromDesk(Project project, Map<String, Object> args) {
        String actor = args.getOrDefault("actor", "desk-user").toString();
        String activationComment = args.containsKey("comment") && args.get("comment") != null
                ? args.get("comment").toString().trim()
                : null;
        Project saved = activate(project, actor);
        if (activationComment != null && !activationComment.isBlank()) {
            saved.addComment("Comment", activationComment, actor);
            saved = save(saved);
        }
        return Map.of(
                "document_type", "Project",
                "name", saved.getName(),
                "status", saved.getStatus(),
                "task_id", saved.getTask(),
                "message", "Project activated successfully.");
    }

    public Optional<Project> getProjectWorkspace(String key) {
        Project hydrated = parseUuid(key)
                .map(uuid -> baobabDB.getById(Project.class, uuid, Fetch.link("task")))
                .orElseGet(() -> baobabDB.get(Project.class, key, Fetch.link("task")));
        return Optional.ofNullable(hydrated);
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
