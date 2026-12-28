package com.baobab.task.service;

import com.baobab.core.Baobab;
import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.DeskLinks;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.service.DocumentService;
import com.baobab.task.document.Project;
import com.baobab.task.document.Task;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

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

    /** The Activate action in Desk, for roles granted {@code activate}. Everything in it is saved together or not at all. */
    @BaobabMethod(permission = "activate")
    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> activate(Project project, Map<String, Object> args) {
        String actor = Baobab.user().getUserEmail();
        if (args.get("comment") instanceof String comment && StringUtils.hasText(comment)) {
            project.addComment("Comment", comment.trim(), actor);
        }
        Project saved = activate(project, actor);
        return Map.of("name", saved.getName(), "status", saved.getStatus(), "message", "The project is active.");
    }

    /**
     * Makes the project active, with a first task to work from when it has none. One unit of work: if the project
     * can't be saved, the first task is not kept either, whichever way this is called.
     */
    @org.springframework.transaction.annotation.Transactional
    public Project activate(Project project, String actor) {
        project.setStatus("Active");
        if (project.getTask() == null) {
            Task kickoff = taskService.createPrimaryTask(project, actor);
            project.setTask(kickoff.getId());
            project.setTaskDoc(kickoff);
        }
        Project saved = save(project);
        realtimeService.publish(RealtimeDispatchRequest.builder()
                .document(saved)
                .category("project.activated")
                .title("Project activated")
                .message("Project " + saved.getProjectName() + " is now active.")
                .actionUrl(DeskLinks.document(saved))
                .payload(Map.of("status", saved.getStatus()))
                .build());
        return saved;
    }
}
