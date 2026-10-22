package com.baobab.task.realtime;

import com.baobab.core.realtime.BaobabRealtimeListener;
import com.baobab.core.realtime.BaobabRealtimePublishedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class TaskRealtimeActivityListener implements BaobabRealtimeListener {

    @Override
    public int order() {
        return 40;
    }

    @Override
    public boolean supports(BaobabRealtimePublishedEvent event) {
        if (event == null || event.message() == null) {
            return false;
        }
        String category = event.message().category();
        return "task.completed".equals(category) || "project.activated".equals(category);
    }

    @Override
    public void onPublished(BaobabRealtimePublishedEvent event) {
        log.info(
                "Observed realtime event [{}] for destination [{}] and target [{}]",
                event.message().category(),
                event.destination(),
                event.targetId());
    }
}
