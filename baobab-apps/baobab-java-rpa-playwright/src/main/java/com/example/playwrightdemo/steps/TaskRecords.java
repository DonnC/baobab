package com.example.playwrightdemo.steps;

import com.baobab.core.Baobab;
import com.baobab.core.automation.AutomationStepContext;
import com.baobab.core.automation.AutomationValidationException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The Task a run works on, read through Baobab's generic document API. This app never depends on the Task app's
 * classes: when Task is not installed, the bot reports that clearly instead of failing to load.
 */
final class TaskRecords {
    static final String TASK = "Task";

    private TaskRecords() {}

    static Map<String, Object> task(AutomationStepContext context) {
        if (Baobab.meta().find(TASK).isEmpty())
            throw new AutomationValidationException("TASK_APP_NOT_INSTALLED", "Install the Task app to use this bot");
        Object type = context.metadata().get("referenceType"), id = context.metadata().get("referenceId");
        if (!TASK.equals(type) || id == null)
            throw new AutomationValidationException("NOT_ABOUT_A_TASK", "Start this bot from a Task, or with --reference Task/<name>");
        // Read as the user the run acts for: their permissions and record scopes apply.
        var task = Baobab.get(TASK, String.valueOf(id))
                .orElseThrow(() -> new AutomationValidationException("TASK_NOT_FOUND", "The Task no longer exists or is out of reach"));
        // fieldValue reads a field whether the document type has its own class or not.
        var values = new LinkedHashMap<String, Object>();
        for (String field : new String[]{"subject", "status", "priority", "description"}) {
            Object value = task.fieldValue(field);
            if (value != null) values.put(field, value);
        }
        values.put("id", String.valueOf(task.getId()));
        values.put("name", task.getName());
        return values;
    }
}
