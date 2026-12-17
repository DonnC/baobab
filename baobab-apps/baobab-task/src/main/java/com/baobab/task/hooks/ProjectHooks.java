package com.baobab.task.hooks;

import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookExecutionMode;
import com.baobab.core.notification.DeskLinks;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.task.document.Project;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class ProjectHooks {

    private final RealtimeService realtimeService;

    public ProjectHooks(RealtimeService realtimeService) {
        this.realtimeService = realtimeService;
    }

    /** Tells open screens that the project changed. Not stored: people who must hear of something get a notification. */
    @BaobabHook(resource = "Project", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC, order = 50)
    public void publishProjectActivity(Project project, HookContext context) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", project.getStatus());
        payload.put("task", project.getTask());
        realtimeService.publish(RealtimeDispatchRequest.builder()
                .document(project)
                .category("project.saved")
                .title("Project updated")
                .message("Project " + project.getProjectName() + " was saved.")
                .actionUrl(DeskLinks.document(project))
                .payload(payload)
                .build());
    }
}
