package com.baobab.task.hooks;

import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.task.document.Task;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
@Slf4j
public class LoggingTaskAssignmentNotifier implements TaskAssignmentNotifier {

    private final RealtimeService realtimeService;

    public LoggingTaskAssignmentNotifier(RealtimeService realtimeService) {
        this.realtimeService = realtimeService;
    }

    @Override
    public void notifyAssignment(Task task, String actor) {
        log.info(
                "Task {} was assigned to {} by {}",
                task.getName(),
                task.getAssignedTo(),
                actor);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("task", task.getName());
        payload.put("project", task.getProject());
        payload.put("actor", actor);
        realtimeService.publish(RealtimeDispatchRequest.builder()
                .userId(task.getAssignedTo())
                .category("notification")
                .title("Task assigned")
                .message("You were assigned task " + task.getSubject() + ".")
                .actionUrl("/desk/task/" + task.getName())
                .payload(payload)
                .build());
    }
}
