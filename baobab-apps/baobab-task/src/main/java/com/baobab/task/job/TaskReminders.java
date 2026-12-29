package com.baobab.task.job;

import com.baobab.core.Baobab;
import com.baobab.core.batch.BatchOutcome;
import com.baobab.core.batch.BatchPage;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobResult;
import com.baobab.core.notification.BaobabNotifications;
import com.baobab.core.notification.Recipient;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.task.notification.TaskNotifications;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Recurring work. Administrators can pause it or change its schedule under Scheduled Jobs in Desk. The reminders go out
 * as a batch: a page of overdue tasks at a time, each page committed and counted, so a restart carries on where it
 * stopped and the job shows how many were reminded.
 */
@Component("taskReminders")
public class TaskReminders {
    private final BaobabNotifications notifications;

    public TaskReminders(BaobabNotifications notifications) {
        this.notifications = notifications;
    }

    @BaobabJob(schedule = "0 0 7 * * *", label = "Overdue task reminders",
            description = "Reminds people each morning of their tasks past the due date.")
    public JobResult remindAboutOverdueTasks() {
        List<FilterCriterion> overdue = List.of(
                new FilterCriterion("status", SqlFilterOperator.NE, "Done"),
                new FilterCriterion("due_date", SqlFilterOperator.LT, LocalDate.now()),
                new FilterCriterion("assigned_to", SqlFilterOperator.NE, null));
        // A schedule has no person behind it, so the batch reads every overdue task.
        String batch = Baobab.batches().over("Task", overdue).asSystem().label("Overdue task reminders")
                .run("taskReminders", "remindPage", Map.of());
        return JobResult.json(Map.of("batch", batch));
    }

    /** One page of overdue tasks. The key keeps a second run on the same day from reminding anyone twice. */
    public BatchOutcome remindPage(BatchPage page) {
        List<BaobabDocument> tasks = page.items(BaobabDocument.class);
        for (BaobabDocument task : tasks) {
            notifications.notify(TaskNotifications.OVERDUE)
                    .document(task)
                    .to(Recipient.field("assigned_to"))
                    .key(TaskNotifications.OVERDUE + ":" + task.getName(), Duration.ofHours(20))
                    .send();
        }
        return BatchOutcome.done(tasks.size());
    }
}
