package com.baobab.task.portal;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import java.util.Map;
import org.springframework.http.ResponseEntity;

/** Independent frontend, ordinary app-owned API; the framework's request filters supply tenant and actor. */
@RestController
@RequestMapping("/api/task/portal")
@PreAuthorize("hasPermission('Task', 'READ') and hasPermission('Project', 'READ')")
public class TaskPortalController {
    private final TaskPortalReadModel model;
    public TaskPortalController(TaskPortalReadModel model) { this.model = model; }
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> invalidQuery(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(Map.of("message", error.getMessage()));
    }
    @GetMapping("/overview") public TaskPortalReadModel.Overview overview() { return model.overview(); }
    @GetMapping("/tasks") public TaskPortalReadModel.TaskPage tasks(
            @RequestParam(defaultValue="") String query, @RequestParam(defaultValue="") String status,
            @RequestParam(defaultValue="") String priority, @RequestParam(required=false) UUID project,
            @RequestParam(defaultValue="25") int limit, @RequestParam(defaultValue="0") int offset) {
        return model.tasks(query, status, priority, project, limit, offset);
    }
}
