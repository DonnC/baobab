package com.baobab.task.job;

import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobResult;
import com.baobab.core.notification.BaobabNotifications;
import com.baobab.core.notification.Recipient;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.task.document.Task;
import com.baobab.task.notification.TaskNotifications;
import com.baobab.task.service.TaskService;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Recurring work. Administrators can pause it or change its schedule under Scheduled Jobs in Desk. */
@Component
public class TaskReminders {

    private static final int PAGE = 200;

    private final TaskService tasks;
    private final BaobabNotifications notifications;

    public TaskReminders(TaskService tasks, BaobabNotifications notifications) {
        this.tasks = tasks;
        this.notifications = notifications;
    }

    @BaobabJob(schedule = "0 0 7 * * *", label = "Overdue task reminders",
            description = "Reminds people each morning of their tasks past the due date.")
    public JobResult remindAboutOverdueTasks() {
        List<FilterCriterion> overdue = List.of(
                new FilterCriterion("status", SqlFilterOperator.NE, "Done"),
                new FilterCriterion("due_date", SqlFilterOperator.LT, LocalDate.now()),
                new FilterCriterion("assigned_to", SqlFilterOperator.NE, null));
        int reminded = 0;
        List<Task> page;
        do {
            page = tasks.getList("Task", overdue, PAGE, reminded);
            page.forEach(this::remind);
            reminded += page.size();
        } while (page.size() == PAGE);
        return JobResult.json(Map.of("reminded", reminded));
    }

    /** The key keeps a second run on the same day from reminding anyone twice. */
    private void remind(Task task) {
        notifications.notify(TaskNotifications.OVERDUE)
                .document(task)
                .to(Recipient.field("assigned_to"))
                .key(TaskNotifications.OVERDUE + ":" + task.getName(), Duration.ofHours(20))
                .send();
    }
}
