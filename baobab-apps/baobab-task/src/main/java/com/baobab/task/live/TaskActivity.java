package com.baobab.task.live;

import com.baobab.core.Baobab;
import java.time.YearMonth;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * What a saved task or timesheet tells the rest of the app, after the save commits. Shows three of Baobab's shared
 * parts: {@code Baobab.uniques} (how many different people worked on tasks each day), {@code Baobab.rankings} (who
 * finished the most tasks this month) and {@code Baobab.streams} (each change to a project's work, kept until
 * {@link ProjectProgress} has handled it, on whichever server).
 */
@Component
public class TaskActivity {
    /** Different people who saved a task, per day. */
    public static final String PEOPLE_WORKING = "task.people-working";
    /** Tasks finished per assignee; the month is added to the name, so each month starts afresh. */
    public static final String DONE_BY = "task.done-by.";
    /** One event per change to a project's tasks or hours: {@code project} (its id). */
    public static final String PROJECT_CHANGES = "task.project-changes";

    /** After a task's save commits (never after a rollback), as the person who saved it. */
    public void afterTaskSave(String actor, boolean becameDone, UUID assignee, UUID project, boolean projectWorkChanged,
                              UUID earlierProject) {
        Baobab.async().afterCommit(() -> {
            taskSaved(actor, becameDone, assignee, project, projectWorkChanged);
            if (earlierProject != null && !earlierProject.equals(project)) projectChanged(earlierProject);
        });
    }

    /** After a timesheet's save commits: the hours on its project changed. */
    public void afterTimesheetSave(UUID project) {
        Baobab.async().afterCommit(() -> projectChanged(project));
    }

    void taskSaved(String actor, boolean becameDone, UUID assignee, UUID project, boolean projectWorkChanged) {
        if (actor != null && !actor.isBlank()) Baobab.uniques(PEOPLE_WORKING).add(actor);
        if (becameDone && assignee != null) Baobab.rankings(doneByThisMonth()).add(assignee.toString());
        if (projectWorkChanged) projectChanged(project);
    }

    /** A project's tasks or hours changed: its progress is counted again soon. */
    public void projectChanged(UUID project) {
        if (project != null) Baobab.streams().named(PROJECT_CHANGES).add(Map.of("project", project.toString()));
    }

    public static String doneByThisMonth() {
        return DONE_BY + YearMonth.now();
    }
}
