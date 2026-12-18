package com.baobab.task.service;

import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.baobab.task.document.Project;
import com.baobab.task.document.SubTaskItem;
import com.baobab.task.document.Task;
import com.baobab.task.hooks.TaskErrors;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class TaskService extends DocumentService<Task> {

    public TaskService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Task.class);
    }

    /** The Complete action in Desk. The assistant may offer it too, and always asks first. */
    @BaobabMethod(assistant = true)
    public Map<String, Object> complete(Task task, Map<String, Object> args) {
        if ("Done".equals(task.getStatus())) {
            throw TaskErrors.ALREADY_DONE.failure("This task is already done.");
        }
        task.setStatus("Done");
        if (args.get("completion_artifact_url") instanceof String url && StringUtils.hasText(url)) {
            task.setCompletionArtifactUrl(url.trim());
        }
        Task saved = save(task);
        return Map.of("name", saved.getName(), "status", saved.getStatus(), "message", "The task is done.");
    }

    /** The first task of a project, with its usual checklist. */
    public Task createPrimaryTask(Project project, String actor) {
        Task task = new Task();
        task.setSubject(project.getProjectName() + " kickoff and delivery plan");
        task.setProject(project.getId());
        task.setProjectDoc(project);
        task.setStatus("Open");
        task.setPriority("High");
        task.setDescription("Coordinate kickoff, milestones, and execution for " + project.getProjectName() + ".");
        task.getSubTaskItems().add(step("Confirm kickoff agenda", "Share agenda with stakeholders before kickoff."));
        task.getSubTaskItems().add(step("Break work into deliverable milestones", null));
        task.addComment("Comment", "Created when project " + project.getProjectName() + " was activated.", actor);
        return save(task);
    }

    private static SubTaskItem step(String title, String notes) {
        SubTaskItem step = new SubTaskItem();
        step.setTitle(title);
        step.setStatus("Todo");
        if (notes != null) {
            step.setNotes(notes);
        }
        return step;
    }
}
