package com.baobab.task.portal;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** App-owned, read-only projection. Writes deliberately use Baobab's document lifecycle API. */
@Service
public class TaskPortalReadModel {
    private final JdbcTemplate jdbc;
    private final BResourceRegistry registry;
    private final BaobabListQueryPlanner planner;
    private final BaobabSecurityService security;
    public TaskPortalReadModel(JdbcTemplate jdbc, BResourceRegistry registry, BaobabListQueryPlanner planner, BaobabSecurityService security) {
        this.jdbc = jdbc; this.registry = registry; this.planner = planner; this.security = security;
    }
    private String tenant() {
        var tenant = TenantContext.requireTenantId();
        if (!security.hasDocumentReadAccess("Task") || !security.hasDocumentReadAccess("Project"))
            throw new AccessDeniedException("Task and Project read permissions are required");
        return tenant;
    }
    private String table(String type) {
        var definition = registry.getRequired(type);
        if (!definition.tenantScoped()) throw new IllegalStateException("Task portal requires tenant-scoped documents");
        return planner.sqlDialect().tableName(definition.tableName());
    }
    public Overview overview() {
        var tenant = tenant();
        var counts = jdbc.queryForMap("SELECT COUNT(*) AS total, "
                + "COALESCE(SUM(CASE WHEN status = 'Done' THEN 1 ELSE 0 END), 0) AS done, "
                + "COALESCE(SUM(CASE WHEN status = 'Blocked' THEN 1 ELSE 0 END), 0) AS blocked, "
                + "COALESCE(SUM(CASE WHEN status <> 'Done' AND due_date < ? THEN 1 ELSE 0 END), 0) AS overdue "
                + "FROM " + table("Task") + " WHERE tenant_id = ?", LocalDate.now(), tenant);
        long total = number(counts, "total"), done = number(counts, "done");
        long projects = jdbc.queryForObject("SELECT COUNT(*) FROM " + table("Project") + " WHERE tenant_id = ?", Long.class, tenant);
        return new Overview(total, total - done, done, number(counts, "blocked"), number(counts, "overdue"), projects,
                Instant.now().toString(), Map.of("readStrategy", "tenant-scoped SQL projection", "writeStrategy", "document lifecycle", "businessDate", LocalDate.now().toString()));
    }
    private long number(Map<String, Object> row, String key) {
        return row.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(key)).map(e -> ((Number)e.getValue()).longValue()).findFirst().orElse(0L);
    }
    public TaskPage tasks(String query, String status, String priority, UUID project, int limit, int offset) {
        var tenant = tenant();
        if (limit < 1 || limit > 100 || offset < 0) throw new IllegalArgumentException("Use a page size of 1–100 and nonnegative offset");
        query = query == null ? "" : query.trim();
        if (query.length() > 120) throw new IllegalArgumentException("Search must be at most 120 characters");
        if ((status != null && status.length() > 40) || (priority != null && priority.length() > 40))
            throw new IllegalArgumentException("Status and priority filters must be at most 40 characters");
        StringBuilder where = new StringBuilder(" WHERE t.tenant_id = ?");
        List<Object> args = new ArrayList<>(List.of(tenant));
        if (!query.isEmpty()) {
            where.append(" AND (LOWER(t.subject) LIKE ? ESCAPE '!' OR LOWER(t.name) LIKE ? ESCAPE '!')");
            var escaped = "%" + query.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            args.add(escaped); args.add(escaped);
        }
        if (status != null && !status.isBlank()) { where.append(" AND t.status = ?"); args.add(status); }
        if (priority != null && !priority.isBlank()) { where.append(" AND t.priority = ?"); args.add(priority); }
        if (project != null) { where.append(" AND t.project = ?"); args.add(project); }
        String from = " FROM " + table("Task") + " t";
        long total = jdbc.queryForObject("SELECT COUNT(*)" + from + where, Long.class, args.toArray());
        args.add(limit); args.add(offset);
        var items = jdbc.query("SELECT t.id, t.name, t.subject, t.status, t.priority, t.due_date, t.project, p.project_name, t.modified_at"
                + from + " LEFT JOIN " + table("Project") + " p ON p.id = t.project AND p.tenant_id = t.tenant_id"
                + where + " ORDER BY CASE WHEN t.status = 'Done' THEN 1 ELSE 0 END, t.due_date NULLS LAST, t.name LIMIT ? OFFSET ?",
                (rs, row) -> new TaskRow(rs.getString("id"), rs.getString("name"), rs.getString("subject"), rs.getString("status"),
                        rs.getString("priority"), rs.getString("due_date"), rs.getString("project"), rs.getString("project_name"),
                        rs.getTimestamp("modified_at") == null ? null : rs.getTimestamp("modified_at").toInstant().toString()), args.toArray());
        return new TaskPage(items, total, limit, offset, Map.of("readStrategy", "tenant-scoped SQL projection"));
    }
    public record Overview(long total, long active, long done, long blocked, long overdue, long projects, String generatedAt, Map<String,Object> metadata) {}
    public record TaskRow(String id, String name, String subject, String status, String priority, String dueDate, String projectId, String projectName, String modifiedAt) {}
    public record TaskPage(List<TaskRow> items, long total, int limit, int offset, Map<String,Object> metadata) {}
}
