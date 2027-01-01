package com.baobab.task.job;

import static org.assertj.core.api.Assertions.assertThat;

import com.baobab.core.batch.BatchOutcome;
import com.baobab.core.batch.BatchPage;
import com.baobab.core.notification.NotificationRequest;
import com.baobab.task.document.Task;
import com.baobab.task.notification.SentNotifications;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class TaskRemindersTest {

    @Test
    void remindsEveryTaskOfEachPageAndNeverTwiceADay() {
        List<NotificationRequest> sent = new ArrayList<>();
        TaskReminders reminders = new TaskReminders(SentNotifications.collecting(sent));

        BatchOutcome first = reminders.remindPage(new BatchPage(1, page(0, 200), Map.of(), "batch", false));
        BatchOutcome last = reminders.remindPage(new BatchPage(2, page(200, 3), Map.of(), "batch", true));

        assertThat(first.done() + last.done()).isEqualTo(203);
        assertThat(sent).hasSize(203).extracting(NotificationRequest::dedupeKey).doesNotHaveDuplicates()
                .contains("task.overdue:TSK-202");
    }

    private static List<Task> page(int from, int size) {
        return IntStream.range(from, from + size).mapToObj(number -> {
            Task task = new Task();
            task.setResourceType("Task");
            task.setName("TSK-" + number);
            return task;
        }).toList();
    }
}
