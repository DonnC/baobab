package com.baobab.testapp;

import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.ListQueryPlan;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.utils.BaobabUuidUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** An app's own endpoint with its own SQL, kept to what the user may read by {@code Baobab.readable}. */
@RestController
@RequestMapping("/api/testapp")
@PreAuthorize("hasPermission('Task', 'READ') and hasPermission('Project', 'READ')")
public class TestAppController {
    private final JdbcTemplate jdbc;
    private final BaobabDB db;
    private final BaobabReadableRecords readable;
    private final FlakyCalls calls;

    public TestAppController(JdbcTemplate jdbc, BaobabDB db, BaobabReadableRecords readable, FlakyCalls calls) {
        this.jdbc = jdbc;
        this.db = db;
        this.readable = readable;
        this.calls = calls;
    }

    @GetMapping("/totals")
    public Map<String, Object> totals() {
        return Map.of("tasks", count("Task"), "projects", count("Project"));
    }

    @GetMapping(path = "/greeting", version = "1")
    public Map<String, Object> greeting() {
        return Map.of("text", "Hello");
    }

    @GetMapping(path = "/greeting", version = "2")
    public Map<String, Object> greetingV2() {
        return Map.of("text", "Hello", "attempts", calls.flaky());
    }

    /** Tasks whose name or subject holds the text. */
    @GetMapping("/tasks")
    public Map<String, Object> tasks(@RequestParam String query) {
        var tasks = readable.of("Task");
        ListQueryPlan ids = tasks.ids();
        List<Object> args = new ArrayList<>(ids.parameters());
        args.add("%" + query + "%");
        args.add("%" + query + "%");
        List<UUID> found = jdbc.query("SELECT t.id FROM " + db.table("Task") + " t WHERE t.id IN (" + ids.sql()
                + ") AND (t.subject LIKE ? OR t.name LIKE ?) ORDER BY t.subject",
                (rows, row) -> BaobabUuidUtils.toUuid(rows.getObject("id")), args.toArray());
        return Map.of("total", found.size(), "items", List.copyOf(tasks.load(found).values()));
    }

    private Long count(String type) {
        ListQueryPlan ids = readable.of(type).ids();
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table(type) + " t WHERE t.id IN (" + ids.sql() + ")",
                Long.class, ids.parameters().toArray());
    }
}
