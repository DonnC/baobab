package com.baobab.task.portal;

import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.ListQueryPlan;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabUuidUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * App-owned, read-only projection. Its SQL counts and pages only the records the user may read, and never filters,
 * sorts or counts by a field hidden from them. Writes deliberately use Baobab's document lifecycle API.
 */
@Service
public class TaskPortalReadModel {
    private static final Map<String, Object> STRATEGY = Map.of("readStrategy", "permission-scoped SQL projection");

    private final JdbcTemplate jdbc;
    private final BaobabDB db;
    private final BaobabReadableRecords readable;
    private final BaobabSecurityService security;

    public TaskPortalReadModel(JdbcTemplate jdbc, BaobabDB db, BaobabReadableRecords readable, BaobabSecurityService security) {
        this.jdbc = jdbc;
        this.db = db;
        this.readable = readable;
        this.security = security;
    }

    private void requireAccess() {
        TenantContext.requireTenantId();
        if (!security.hasDocumentReadAccess("Task") || !security.hasDocumentReadAccess("Project")) {
            throw new AccessDeniedException("Task and Project read permissions are required");
        }
    }

    /** A total is null when it would need a field the user may not see. */
    public Overview overview() {
        requireAccess();
        var tasks = readable.of("Task");
        Set<String> hidden = tasks.hiddenFields();
        long total = count("Task", tasks.ids(), "");
        Long done = null, blocked = null, overdue = null;
        if (!hidden.contains("status")) {
            done = count("Task", tasks.ids(), " AND t.status = 'Done'");
            blocked = count("Task", tasks.ids(), " AND t.status = 'Blocked'");
            if (!hidden.contains("due_date")) {
                overdue = count("Task", tasks.ids(), " AND t.status <> 'Done' AND t.due_date < ?", LocalDate.now());
            }
        }
        long projects = count("Project", readable.of("Project").ids(), "");
        return new Overview(total, done == null ? null : total - done, done, blocked, overdue, projects, Instant.now().toString(),
                Map.of("readStrategy", STRATEGY.get("readStrategy"), "writeStrategy", "document lifecycle",
                        "businessDate", LocalDate.now().toString()));
    }

    private long count(String type, ListQueryPlan ids, String condition, Object... values) {
        List<Object> args = new ArrayList<>(ids.parameters());
        args.addAll(List.of(values));
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table(type) + " t WHERE t.id IN (" + ids.sql() + ")" + condition,
                Long.class, args.toArray());
    }

    public TaskPage tasks(String query, String status, String priority, UUID project, int limit, int offset) {
        requireAccess();
        if (limit < 1 || limit > 100 || offset < 0) throw new IllegalArgumentException("Use a page size of 1–100 and nonnegative offset");
        query = query == null ? "" : query.trim();
        if (query.length() > 120) throw new IllegalArgumentException("Search must be at most 120 characters");
        if ((status != null && status.length() > 40) || (priority != null && priority.length() > 40))
            throw new IllegalArgumentException("Status and priority filters must be at most 40 characters");

        var tasks = readable.of("Task");
        Set<String> hidden = tasks.hiddenFields();
        ListQueryPlan ids = tasks.ids();
        StringBuilder where = new StringBuilder(" WHERE t.id IN (").append(ids.sql()).append(")");
        List<Object> args = new ArrayList<>(ids.parameters());
        if (!query.isEmpty()) {
            List<String> searched = List.of("subject", "name").stream().filter(field -> !hidden.contains(field)).toList();
            if (searched.isEmpty()) throw new IllegalArgumentException("Tasks cannot be searched");
            where.append(" AND (").append(String.join(" OR ", searched.stream()
                    .map(field -> "LOWER(t." + field + ") LIKE ? ESCAPE '!'").toList())).append(")");
            var escaped = "%" + query.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            searched.forEach(field -> args.add(escaped));
        }
        if (status != null && !status.isBlank()) equal(where, args, hidden, "status", status);
        if (priority != null && !priority.isBlank()) equal(where, args, hidden, "priority", priority);
        if (project != null) equal(where, args, hidden, "project", project);

        String from = " FROM " + db.table("Task") + " t";
        long total = jdbc.queryForObject("SELECT COUNT(*)" + from + where, Long.class, args.toArray());
        List<String> order = new ArrayList<>();
        if (!hidden.contains("status")) order.add("CASE WHEN t.status = 'Done' THEN 1 ELSE 0 END");
        if (!hidden.contains("due_date")) order.add("t.due_date NULLS LAST");
        order.add(hidden.contains("name") ? "t.id" : "t.name");
        args.add(limit);
        args.add(offset);
        List<UUID> page = jdbc.query("SELECT t.id" + from + where + " ORDER BY " + String.join(", ", order) + " LIMIT ? OFFSET ?",
                (rs, row) -> BaobabUuidUtils.toUuid(rs.getObject("id")), args.toArray());

        var rows = tasks.load(page);
        List<UUID> projectIds = rows.values().stream().map(row -> projectId(row)).filter(Objects::nonNull).distinct().toList();
        var projects = readable.of("Project").load(projectIds);
        var items = rows.entrySet().stream().map(entry -> {
            Map<String, Object> row = entry.getValue();
            UUID projectId = projectId(row);
            return new TaskRow(entry.getKey().toString(), text(row, "name"), text(row, "subject"), text(row, "status"),
                    text(row, "priority"), text(row, "due_date"), text(row, "project"),
                    projectId == null ? null : text(projects.getOrDefault(projectId, Map.of()), "project_name"), text(row, "modified_at"));
        }).toList();
        return new TaskPage(items, total, limit, offset, STRATEGY);
    }

    private static void equal(StringBuilder where, List<Object> args, Set<String> hidden, String field, Object value) {
        if (hidden.contains(field)) throw new IllegalArgumentException("Tasks cannot be filtered by " + field);
        where.append(" AND t.").append(field).append(" = ?");
        args.add(value);
    }

    /** Null also when a field policy masks the link. */
    private static UUID projectId(Map<String, Object> row) {
        return BaobabUuidUtils.parseUuid(row.get("project")).orElse(null);
    }

    private static String text(Map<String, Object> row, String field) {
        Object value = row.get(field);
        return value == null ? null : value.toString();
    }

    public record Overview(long total, Long active, Long done, Long blocked, Long overdue, long projects, String generatedAt, Map<String, Object> metadata) {}
    public record TaskRow(String id, String name, String subject, String status, String priority, String dueDate, String projectId, String projectName, String modifiedAt) {}
    public record TaskPage(List<TaskRow> items, long total, int limit, int offset, Map<String, Object> metadata) {}
}
