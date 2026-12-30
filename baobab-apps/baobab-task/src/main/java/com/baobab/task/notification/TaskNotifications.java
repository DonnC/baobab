package com.baobab.task.notification;

import com.baobab.core.notification.NotificationEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What Task tells people about. Administrators can reword each one with a Notification Template, and people can mute it. */
@Configuration
public class TaskNotifications {

    public static final String ASSIGNED = "task.assigned";
    public static final String OVERDUE = "task.overdue";
    public static final String PROJECT_ACTIVATED = "task.project-activated";
    public static final String PROJECT_TEAM = "task.project-team";

    @Bean
    NotificationEvent taskAssigned() {
        return NotificationEvent.of(ASSIGNED, "Task assigned").about("Task")
                .describe("Someone gave you a task.")
                .subject("New task: {{ doc.subject }}")
                .body("<p>{{ recipient.full_name }}, {{ doc.subject }} is yours.</p>");
    }

    @Bean
    NotificationEvent taskOverdue() {
        return NotificationEvent.of(OVERDUE, "Task overdue").about("Task")
                .describe("A task assigned to you is past its due date.")
                .subject("Overdue: {{ doc.subject }}")
                .body("<p>{{ recipient.full_name }}, {{ doc.subject }} was due on {{ doc.due_date }}.</p>");
    }

    @Bean
    NotificationEvent projectActivated() {
        return NotificationEvent.of(PROJECT_ACTIVATED, "Project activated").about("Project")
                .describe("A project you sponsor is now active.")
                .subject("Active: {{ doc.project_name }}")
                .body("<p>{{ recipient.full_name }}, {{ doc.project_name }} is now active. Its brief is attached to the project.</p>");
    }

    /** A pop-up for everyone with a task on a project when it starts: see ProjectService.activate. */
    @Bean
    NotificationEvent projectTeam() {
        return NotificationEvent.of(PROJECT_TEAM, "Project started").about("Project")
                .describe("A project you have a task on is now active.")
                .subject("You're on {{ doc.project_name }}")
                .body("<p>{{ recipient.full_name }}, <b>{{ doc.project_name }}</b> is now active and you have work on it.</p>"
                        + "<p>Open the project to see its brief and your tasks.</p>");
    }
}
