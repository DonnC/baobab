package com.baobab.task.service;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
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

@Service
public class TaskService extends DocumentService<Task> {

    private final RealtimeService realtimeService;

    public TaskService(BaobabDB baobabDB, BResourceRegistry resourceRegistry, RealtimeService realtimeService) {
        super(baobabDB, resourceRegistry, Task.class);
        this.realtimeService = realtimeService;
    }

    public Task createPrimaryTask(Project project, String actor) {
        Task task = new Task();
        task.setSubject(project.getProjectName() + " kickoff and delivery plan");
        task.setProject(project.getName());
        task.setStatus("Open");
        task.setPriority("High");
        task.setDescription("Coordinate kickoff, milestones, and execution for " + project.getProjectName() + ".");
        task.setAssignedTo(actor);
        SubTaskItem kickoffAgenda = createSubTask(task, "Confirm kickoff agenda", actor);
        kickoffAgenda.setNotes("Share agenda with stakeholders before kickoff.");
        createSubTask(task, "Break work into deliverable milestones", actor);
        task.addComment("Comment", "Task created as the primary execution lane for project " + project.getProjectName() + ".", actor);
        return save(task);
    }

    public Task addSubTask(Task task, String title, String assignedTo, LocalDate dueDate) {
        SubTaskItem subTaskItem = createSubTask(task, title, assignedTo);
        subTaskItem.setDueDate(dueDate);
        return save(task);
    }

    public Task complete(Task task) {
        return complete(task, null);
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
        realtimeService.publishDocumentEvent(
                saved,
                "task.completed",
                "Task completed",
                "Task " + saved.getSubject() + " was completed.",
                "/desk/task/" + saved.getName(),
                payload);
        return saved;
    }

    public Optional<Task> getTaskWorkspace(String key) {
        return getDocument("Task", key);
    }

    private SubTaskItem createSubTask(Task task, String title, String assignedTo) {
        SubTaskItem subTaskItem = new SubTaskItem();
        subTaskItem.setTitle(title);
        subTaskItem.setAssignedTo(assignedTo);
        subTaskItem.setStatus("Todo");
        task.getSubTaskItems().add(subTaskItem);
        return subTaskItem;
    }
}
