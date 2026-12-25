package com.baobab.task.assistant;

import com.baobab.core.ai.BaobabAiTools;
import com.baobab.task.portal.TaskPortalReadModel;
import org.springframework.ai.tool.annotation.Tool;

/** What Desk's assistant and other AI clients can ask Task. Finishing a task is {@code TaskService.complete}. */
@BaobabAiTools
public class TaskTools {

    private final TaskPortalReadModel model;

    public TaskTools(TaskPortalReadModel model) {
        this.model = model;
    }

    @com.baobab.core.ai.BaobabAiReadsRecords("Read task totals")
    @Tool(description = "How the user's workspace is doing: how many tasks are unfinished, done, blocked and past due, "
            + "and how many projects there are. Counts only what the user may read.")
    public TaskPortalReadModel.Overview taskTotals() {
        return model.overview();
    }
}
