package com.baobab.task.portal;

import com.baobab.core.Baobab;
import com.baobab.core.cache.BaobabCached;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.ListQueryPlan;
import com.baobab.core.query.BaobabQueries;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.utils.BaobabUuidUtils;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Task's own SQL, for totals and a search a document list cannot express. It counts and pages only the records the
 * user may read ({@link BaobabReadableRecords} refuses anyone without read permission), and never filters, sorts or
 * counts by a field hidden from them. Writes go through the document API.
 */
@Service
public class TaskPortalReadModel {

    private final JdbcClient jdbc;
    private final BaobabDB db;
    private final BaobabReadableRecords readable;
    private final BaobabQueries queries;

    public TaskPortalReadModel(JdbcClient jdbc, BaobabDB db, BaobabReadableRecords readable, BaobabQueries queries) {
        this.queries = queries;
        this.jdbc = jdbc;
        this.db = db;
        this.readable = readable;
    }

    /** A total is null when it would need a field the user may not see. */
    public record Overview(long total, Long active, Long done, Long blocked, Long overdue, long projects) {}

    public record TaskRow(String id, String name, String subject, String status, String priority, String dueDate,
            String projectId, String projectName, String modifiedAt) {}

    public record TaskPage(List<TaskRow> items, long total, int limit, int offset) {}

    /** The Task and Project change counts, to pass to {@link #overview(String)}. */
    public static String changes() {
        var counters = Baobab.counters();
        return counters.recordChanges("Task") + "." + counters.recordChanges("Project");
    }

    /**
     * The person's task numbers. Kept per person in the shared cache: {@code changes} is the Task and Project change
     * counts, so any change to either gives a new entry and the numbers are never stale, while repeated reads between
     * changes cost nothing. A change to the person's roles shows within the five minutes an entry is kept.
     */
    @BaobabCached(name = "task.portal-overview", ttl = 300, scope = BaobabCached.Scope.USER)
    public Overview overview(String changes) {
        // A query applies the same permissions, record limits and hidden fields as a list, so each count is
        // only what this person may see. One grouped query gives the total and each status.
        long projects = number(queries.query("Project").count("n").first());
        Set<String> hidden = readable.of("Task").hiddenFields();
        if (hidden.contains("status")) {
            return new Overview(number(queries.query("Task").count("n").first()), null, null, null, null, projects);
        }
        Map<String, Long> byStatus = new HashMap<>();
        queries.query("Task").select("status").count("n").groupBy("status").rows()
                .forEach(row -> byStatus.put(String.valueOf(row.get("status")), ((Number) row.get("n")).longValue()));
        long total = byStatus.values().stream().mapToLong(Long::longValue).sum();
        long done = byStatus.getOrDefault("Done", 0L);
        Long overdue = hidden.contains("due_date") ? null : number(queries.query("Task")
                .where("status", "!=", "Done").where("due_date", "<", LocalDate.now()).count("n").first());
        return new Overview(total, total - done, done, byStatus.getOrDefault("Blocked", 0L), overdue, projects);
    }

    private static long number(Optional<Map<String, Object>> row) {
        return row.map(found -> ((Number) found.get("n")).longValue()).orElse(0L);
    }

    public TaskPage tasks(TaskQuery query) {
        query.check();
        var tasks = readable.of("Task");
        var projects = readable.of("Project");
        Conditions where = new Conditions(tasks.ids(), tasks.hiddenFields());
        where.search(query.query(), "subject", "name");
        where.equal("status", query.status());
        where.equal("priority", query.priority());
        where.equal("project", query.project());

        String from = " FROM " + db.table("Task") + " t WHERE " + where.sql;
        long total = jdbc.sql("SELECT COUNT(*)" + from).params(where.values).query(Long.class).single();
        List<UUID> page = jdbc.sql("SELECT t.id" + from + " ORDER BY " + order(where.hidden) + " LIMIT ? OFFSET ?")
                .params(where.values).param(query.limit()).param(query.offset())
                .query((row, number) -> BaobabUuidUtils.toUuid(row.getObject("id"))).list();

        var rows = tasks.load(page);
        var projectRows = projects.load(rows.values().stream().map(TaskPortalReadModel::projectId)
                .filter(Objects::nonNull).distinct().toList());
        var items = rows.entrySet().stream()
                .map(entry -> row(entry.getKey(), entry.getValue(), projectRows)).toList();
        return new TaskPage(items, total, query.limit(), query.offset());
    }

    /** Unfinished work first, soonest due first. */
    private static String order(Set<String> hidden) {
        List<String> order = new ArrayList<>();
        if (!hidden.contains("status")) {
            order.add("CASE WHEN t.status = 'Done' THEN 1 ELSE 0 END");
        }
        if (!hidden.contains("due_date")) {
            order.add("t.due_date NULLS LAST");
        }
        order.add(hidden.contains("name") ? "t.id" : "t.name");
        return String.join(", ", order);
    }

    private static TaskRow row(UUID id, Map<String, Object> task, Map<UUID, Map<String, Object>> projects) {
        UUID projectId = projectId(task);
        return new TaskRow(id.toString(), text(task, "name"), text(task, "subject"), text(task, "status"),
                text(task, "priority"), text(task, "due_date"), text(task, "project"),
                projectId == null ? null : text(projects.getOrDefault(projectId, Map.of()), "project_name"),
                text(task, "modified_at"));
    }

    /** Null also when a field policy masks the link. */
    private static UUID projectId(Map<String, Object> task) {
        return BaobabUuidUtils.parseUuid(task.get("project")).orElse(null);
    }

    private static String text(Map<String, Object> row, String field) {
        Object value = row.get(field);
        return value == null ? null : value.toString();
    }

    /** The WHERE clause and its values. Asking about a hidden field is refused: the answer would reveal it. */
    private static final class Conditions {
        private final StringBuilder sql;
        private final List<Object> values;
        private final Set<String> hidden;

        private Conditions(ListQueryPlan ids, Set<String> hidden) {
            this.sql = new StringBuilder("t.id IN (").append(ids.sql()).append(")");
            this.values = new ArrayList<>(ids.parameters());
            this.hidden = hidden;
        }

        private void equal(String field, Object value) {
            if (value == null) {
                return;
            }
            if (hidden.contains(field)) {
                throw new BaobabValidationException("Tasks cannot be filtered by " + field + ".");
            }
            sql.append(" AND t.").append(field).append(" = ?");
            values.add(value);
        }

        private void search(String text, String... fields) {
            if (text.isEmpty()) {
                return;
            }
            List<String> searched = Arrays.stream(fields).filter(field -> !hidden.contains(field)).toList();
            if (searched.isEmpty()) {
                throw new BaobabValidationException("Tasks cannot be searched.");
            }
            String pattern = "%" + text.toLowerCase(Locale.ROOT)
                    .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            sql.append(" AND (").append(String.join(" OR ", searched.stream()
                    .map(field -> "LOWER(t." + field + ") LIKE ? ESCAPE '!'").toList())).append(")");
            searched.forEach(field -> values.add(pattern));
        }
    }
}
