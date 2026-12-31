package com.baobab.task.portal;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The portal's own endpoints: reads a document list cannot express. Baobab supplies the workspace and the user. */
@RestController
@RequestMapping("/api/task/portal")
public class TaskPortalController {

    private final TaskPortalReadModel model;

    public TaskPortalController(TaskPortalReadModel model) {
        this.model = model;
    }

    @GetMapping("/overview")
    public TaskPortalReadModel.Overview overview() {
        return model.overview(TaskPortalReadModel.changes());
    }

    @GetMapping("/tasks")
    public TaskPortalReadModel.TaskPage tasks(@ModelAttribute TaskQuery query) {
        return model.tasks(query);
    }
}
