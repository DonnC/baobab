package com.baobab.task.service;

import com.baobab.core.Baobab;
import com.baobab.core.cache.BaobabCached;
import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.DeskLinks;
import com.baobab.core.notification.Recipient;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.security.BaobabCan;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.task.document.Project;
import com.baobab.task.document.Task;
import com.baobab.task.notification.TaskNotifications;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class ProjectService extends DocumentService<Project> {

    private final TaskService taskService;
    private final RealtimeService realtimeService;
    private final ProjectBriefs briefs;

    public ProjectService(
            BaobabDB baobabDB,
            BResourceRegistry resourceRegistry,
            TaskService taskService,
            RealtimeService realtimeService,
            ProjectBriefs briefs) {
        super(baobabDB, resourceRegistry, Project.class);
        this.taskService = taskService;
        this.realtimeService = realtimeService;
        this.briefs = briefs;
    }

    /**
     * The Activate action in Desk, for roles granted {@code activate}, and for the project's sponsor through their
     * Sponsor relation to this project. Everything in it is saved together or not at all.
     */
    @BaobabMethod(permission = "activate")
    @Transactional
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
    @Transactional
    public Project activate(Project project, String actor) {
        project.setStatus("Active");
        if (project.getTask() == null) {
            Task kickoff = taskService.createPrimaryTask(project, actor);
            project.setTask(kickoff.getId());
            project.setTaskDoc(kickoff);
        }
        Project saved = save(project);
        briefs.afterActivation(saved.getName());
        String sponsor = saved.fieldValue("sponsor", String.class);
        if (sponsor != null && !sponsor.isBlank()) {
            // Recorded with this save and sent once it commits.
            Baobab.notify(TaskNotifications.PROJECT_ACTIVATED).document(saved).to(Recipient.field("sponsor")).send();
        }
        // Everyone with a task on it sees a pop-up the next time they open Desk, with a button to the project.
        List<Recipient> team = team(saved);
        if (!team.isEmpty()) {
            Baobab.notify(TaskNotifications.PROJECT_TEAM).document(saved).to(team)
                    .dialog(Duration.ofDays(7))
                    .action("Open project", DeskLinks.document(saved))
                    .send();
        }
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

    /** Most people a project's start pop-up goes to; a bigger team is better reached through a role. */
    static final int MOST_TEAM_PEOPLE = 200;

    /** The people assigned a task on the project: two bounded queries, whatever the number of tasks. */
    private List<Recipient> team(Project project) {
        if (project.getId() == null) return List.of();
        String id = project.getId().toString();
        List<Object> people = Baobab.asSystem(() -> Baobab.query("Task").where("project", "=", id)
                        .groupBy("assigned_to").count("tasks").limit(MOST_TEAM_PEOPLE).rows())
                .stream().map(row -> row.get("assigned_to")).filter(Objects::nonNull).map(Object.class::cast).toList();
        if (people.isEmpty()) return List.of();
        // A User link keeps the user's id; a notice goes to their email.
        return Baobab.asSystem(() -> Baobab.query("User").select("email").where("id", "in", people).limit(MOST_TEAM_PEOPLE).rows())
                .stream().map(row -> row.get("email")).filter(email -> email instanceof String text && !text.isBlank())
                .map(email -> Recipient.user((String) email)).toList();
    }

    /** The shared cache of {@link #progress}; {@code ProjectProgress} drops a project's entry when its work changes. */
    public static final String PROGRESS_CACHE = "task.project-progress";

    /**
     * How far a project has got, for the assistant: its tasks by status, the hours logged on it (cancelled timesheets
     * left out, so an amended one counts once) and of those the approved hours, from submitted timesheets.
     */
    public record Progress(String project, Map<String, Long> tasksByStatus, double hoursLogged, double hoursApproved) {}

    /**
     * The project's progress, for someone who may read it: {@code @BaobabCan} checks this project, with its record
     * scopes, shares and relations, before the method runs. Both totals are counted in the database, at the same time.
     * They are counted as the framework, since only totals leave: a sponsor sees how far their project has got without
     * a right to read every task and timesheet in it. The answer is kept in the shared cache for every reader, after
     * the {@code @BaobabCan} check, and dropped when the project's tasks or hours change.
     */
    @BaobabCan(document = "Project", action = "READ", record = "#name")
    @BaobabCached(name = PROGRESS_CACHE, ttl = 3600)
    public Progress progress(String name) {
        Project project = Baobab.get("Project", name).map(Project.class::cast)
                .orElseThrow(() -> new BaobabNotFoundException("Project", name));
        String id = project.getId().toString();
        try (var both = Baobab.async().name("task.project-progress").within(Duration.ofSeconds(5)).group()) {
            var byStatus = both.fork(() -> Baobab.asSystem(() -> Baobab.query("Task").where("project", "=", id).groupBy("status").count("tasks").rows()));
            var hours = both.fork(() -> Baobab.asSystem(() -> Baobab.query("Timesheet").where("project", "=", id)
                    .groupBy("docstatus").sum("hours", "hours").rows()));
            both.join();
            Map<String, Long> tasks = new LinkedHashMap<>();
            for (Map<String, Object> row : byStatus.get())
                tasks.put(String.valueOf(row.get("status")), ((Number) row.get("tasks")).longValue());
            double logged = 0, approved = 0;
            for (Map<String, Object> row : hours.get()) {
                int status = row.get("docstatus") instanceof Number number ? number.intValue() : 0;
                double sum = row.get("hours") instanceof Number number ? number.doubleValue() : 0;
                if (status == BaobabConstants.DOCSTATUS_CANCELLED) continue;
                logged += sum;
                if (status == BaobabConstants.DOCSTATUS_SUBMITTED) approved += sum;
            }
            return new Progress(project.getName(), tasks, logged, approved);
        }
    }
}
