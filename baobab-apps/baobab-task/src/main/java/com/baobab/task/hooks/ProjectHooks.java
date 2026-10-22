package com.baobab.task.hooks;

import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookExecutionMode;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.task.document.Project;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Component
public class ProjectHooks {

    private final RealtimeService realtimeService;

    public ProjectHooks(RealtimeService realtimeService) {
        this.realtimeService = realtimeService;
    }

    @BaobabHook(resource = "Project", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC, order = 50)
    public void publishProjectActivity(Project project, HookContext context) {
        log.info("Project async hook observed save {}", context);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", project.getStatus());
        payload.put("task", project.getTask());
        realtimeService.publish(RealtimeDispatchRequest.builder()
                .document(project)
                .category("project.saved")
                .title("Project updated")
                .message("Project " + project.getProjectName() + " was saved.")
                .actionUrl("/desk/project/" + project.getName())
                .payload(payload)
                .build());
    }
}
