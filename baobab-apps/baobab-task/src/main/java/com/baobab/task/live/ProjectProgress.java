package com.baobab.task.live;

import com.baobab.core.Baobab;
import com.baobab.core.cache.BaobabCached;
import com.baobab.core.stream.BaobabOnStream;
import com.baobab.core.stream.StreamEvent;
import com.baobab.task.service.ProjectService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Keeps {@link ProjectService#progress} fresh. That method is {@code @BaobabCached}, so every reader of a project
 * shares one count; each change to the project's tasks or hours drops it. Finishing 500 tasks at once (a bulk edit or
 * an import) sends 500 events, but {@code Baobab.coalesce} drops each project's count at most once every 5 seconds,
 * plus once at the end.
 */
@Component
public class ProjectProgress {

    @BaobabOnStream(stream = TaskActivity.PROJECT_CHANGES, group = "project-progress")
    void projectChanged(StreamEvent event) {
        String project = event.text("project");
        if (project == null) return;
        Baobab.coalesce("task.project-progress." + project).atMostEvery(Duration.ofSeconds(5)).run(() -> drop(project));
    }

    private static void drop(String projectId) {
        List<Map<String, Object>> found = Baobab.asSystem(() -> Baobab.query("Project").select("name").where("id", "=", projectId).limit(1).rows());
        if (found.isEmpty()) return;
        Baobab.cache(ProjectService.PROGRESS_CACHE).evict(BaobabCached.Key.of(String.valueOf(found.getFirst().get("name"))));
    }
}
