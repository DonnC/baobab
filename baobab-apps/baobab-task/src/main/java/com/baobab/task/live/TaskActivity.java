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
 * {@link ProjectProgress} has handled it, on whichever server). It also shows {@code Baobab.redis("task")}, direct
 * Redis in the app's own key space, for what the shared parts don't cover: one hash of who last worked on each
 * project and when, read without a database query.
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
        afterTimesheetSave(null, project);
    }

    /** After a timesheet's save commits: the hours on its project changed, and {@code actor} worked on it. */
    public void afterTimesheetSave(String actor, UUID project) {
        Baobab.async().afterCommit(() -> {
            projectChanged(project);
            workedOn(actor, project);
        });
    }

    /** One Redis hash per workspace: project id → "person|time". Kept 30 days after the last change. */
    public static final String LAST_WORKED = "last-worked";

    void workedOn(String actor, UUID project) {
        if (actor == null || actor.isBlank() || project == null) return;
        var redis = Baobab.redis("task");
        if (!redis.available()) return; // Without Redis the portal just does not say it.
        redis.command("HSET", LAST_WORKED, project.toString(), actor + "|" + java.time.Instant.now());
        redis.command("EXPIRE", LAST_WORKED, String.valueOf(30 * 86400));
    }

    /** Who last logged time or saved a task on a project, and when; empty without Redis or when nobody has. */
    public static java.util.Optional<LastWorked> lastWorked(UUID project) {
        var redis = Baobab.redis("task");
        if (project == null || !redis.available()) return java.util.Optional.empty();
        Object value = redis.command("HGET", LAST_WORKED, project.toString());
        if (!(value instanceof String text) || text.indexOf('|') < 0) return java.util.Optional.empty();
        int bar = text.lastIndexOf('|');
        return java.util.Optional.of(new LastWorked(text.substring(0, bar), java.time.Instant.parse(text.substring(bar + 1))));
    }

    public record LastWorked(String by, java.time.Instant at) {}

    void taskSaved(String actor, boolean becameDone, UUID assignee, UUID project, boolean projectWorkChanged) {
        if (actor != null && !actor.isBlank()) Baobab.uniques(PEOPLE_WORKING).add(actor);
        if (becameDone && assignee != null) Baobab.rankings(doneByThisMonth()).add(assignee.toString());
        if (projectWorkChanged) projectChanged(project);
        if (projectWorkChanged) workedOn(actor, project);
    }

    /** A project's tasks or hours changed: its progress is counted again soon. */
    public void projectChanged(UUID project) {
        if (project != null) Baobab.streams().named(PROJECT_CHANGES).add(Map.of("project", project.toString()));
    }

    public static String doneByThisMonth() {
        return DONE_BY + YearMonth.now();
    }
}
