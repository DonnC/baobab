package com.baobab.task.hooks;

import com.baobab.task.document.Task;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class LoggingTaskAssignmentNotifier implements TaskAssignmentNotifier {

    @Override
    public void notifyAssignment(Task task, String actor) {
        log.info(
                "Task {} was assigned to {} by {}",
                task.getName(),
                task.getAssignedTo(),
                actor);
    }
}
