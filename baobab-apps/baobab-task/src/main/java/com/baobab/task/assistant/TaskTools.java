package com.baobab.task.assistant;

import com.baobab.core.ai.BaobabAiTools;
import com.baobab.task.portal.TaskPortalReadModel;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/** What Desk's assistant and other AI clients can ask Task. Finishing a task is {@code TaskService.complete}. */
@BaobabAiTools
public class TaskTools {

    private final TaskPortalReadModel model;
    private final com.baobab.task.service.ProjectService projects;

    public TaskTools(TaskPortalReadModel model, com.baobab.task.service.ProjectService projects) {
        this.model = model;
        this.projects = projects;
    }

    @com.baobab.core.ai.BaobabAiReadsRecords("Read task totals")
    @Tool(description = "How the user's workspace is doing: how many tasks are unfinished, done, blocked and past due, "
            + "and how many projects there are. Counts only what the user may read.")
    public TaskPortalReadModel.Overview taskTotals() {
        return model.overview(TaskPortalReadModel.changes());
    }

    @com.baobab.core.ai.BaobabAiReadsRecords("Read a project's progress")
    @Tool(description = "How far one project has got: its tasks by status and the hours logged on it. "
            + "Only for a project the user may open.")
    public com.baobab.task.service.ProjectService.Progress projectProgress(
            @ToolParam(description = "The project's reference, such as PRJ-2026-00001") String project) {
        return projects.progress(project);
    }
}
