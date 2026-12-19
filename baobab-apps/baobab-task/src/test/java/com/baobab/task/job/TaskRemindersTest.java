package com.baobab.task.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.baobab.core.notification.NotificationRequest;
import com.baobab.task.document.Task;
import com.baobab.task.notification.SentNotifications;
import com.baobab.task.service.TaskService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class TaskRemindersTest {

    @Test
    void remindsEveryPageOfOverdueTasksAndNeverTwiceADay() {
        TaskService tasks = mock(TaskService.class);
        when(tasks.getList(eq("Task"), anyList(), anyInt(), eq(0))).thenReturn(page(0, 200));
        when(tasks.getList(eq("Task"), anyList(), anyInt(), eq(200))).thenReturn(page(200, 3));
        List<NotificationRequest> sent = new ArrayList<>();

        var result = new TaskReminders(tasks, SentNotifications.collecting(sent)).remindAboutOverdueTasks();

        assertThat(result.value()).isEqualTo(Map.of("reminded", 203));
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
