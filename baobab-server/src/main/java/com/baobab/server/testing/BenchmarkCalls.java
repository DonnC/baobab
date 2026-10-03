package com.baobab.server.testing;

import com.baobab.core.document.*;
import com.baobab.core.metadata.*;
import com.baobab.core.persistence.*;
import com.baobab.core.realtime.*;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;

/** Fixed, bounded, privileged fixtures: never available outside the guarded disposable load-test profile. */
@RestController
@Profile("load-test")
@RequestMapping("/api/testing/benchmark")
public class BenchmarkCalls {
    public static final String RESOURCE = "Project";
    public static final String PREFIX = "benchmark-";
    public static final String DESTINATION = "/topic/documents";
    public static final Set<String> PATHS = Set.of("service", "db-save", "db-append", "sql-single",
            "sql-batch", "notify-service", "notify-direct", "service-update", "db-update", "sql-update");
    private final GenericDocumentService documents;
    private final BaobabDB db;
    private final BResourceRegistry registry;
    private final JdbcTemplate jdbc;
    private final BaobabSqlDialect dialect;
    private final RealtimeService realtime;
    private final RealtimePublisher publisher;

    public BenchmarkCalls(GenericDocumentService documents, BaobabDB db, BResourceRegistry registry,
                          JdbcTemplate jdbc, BaobabListQueryPlanner planner, RealtimeService realtime,
                          RealtimePublisher publisher) {
        this.documents = documents; this.db = db; this.registry = registry; this.jdbc = jdbc;
        this.dialect = planner.sqlDialect(); this.realtime = realtime; this.publisher = publisher;
    }

    public record Result(String path, int units, String unit, long executionNanos) { }

    @PostMapping("/{path}")
    @PreAuthorize("hasPermission('Project', 'CREATE') and (!#path.endsWith('-update') or hasPermission('Project', 'WRITE'))")
    @Transactional
    public Result write(@PathVariable String path, @RequestParam(defaultValue = "1") int count) {
        if (!PATHS.contains(path) || count < 1 || count > 100)
            throw new IllegalArgumentException("Unknown benchmark path or count outside 1..100");
        String tenant = TenantContext.requireTenantId();
        long start = System.nanoTime();
        if (path.startsWith("notify-")) {
            for (int i = 0; i < count; i++) {
                Map<String, Object> payload = Map.of("benchmark", true);
                if (path.equals("notify-service")) {
                    realtime.publish(RealtimeDispatchRequest.builder().tenantId(tenant).destination(DESTINATION)
                            .category("benchmark").title("Benchmark").message("Isolated dispatch").payload(payload).build());
                } else {
                    publisher.publishToTenant(tenant, DESTINATION, RealtimeMessage.builder()
                            .category("benchmark").title("Benchmark").message("Isolated dispatch").payload(payload).build());
                }
            }
            return new Result(path, count, "messages", System.nanoTime() - start);
        }
        var definition = registry.getRequired(RESOURCE);
        List<Object[]> batch = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            var doc = fixture(tenant);
            switch (path) {
                case "service" -> documents.insert(RESOURCE, doc);
                case "service-update" -> {
                    documents.insert(RESOURCE, doc);
                    doc.getData().put("status", "Done");
                    documents.save(doc);
                }
                case "db-update" -> {
                    db.save(definition, doc, SaveOptions.defaultSave());
                    doc.getData().put("status", "Done");
                    db.save(definition, doc, SaveOptions.defaultSave());
                }
                case "db-save" -> db.save(definition, doc, SaveOptions.defaultSave());
                case "db-append" -> db.save(definition, doc, SaveOptions.appendOnlyInsert());
                case "sql-single", "sql-batch", "sql-update" -> {
                    Object[] args = {doc.getId(), doc.getName(), tenant, doc.getOwner(),
                            dialect.jdbcValue(doc.getCreatedAt()), dialect.jdbcValue(doc.getModifiedAt()),
                            doc.getCreatedBy(), doc.getModifiedBy(), 0, 0L,
                            doc.getName(), "Planning", LocalDate.of(2026, 1, 1),
                            "{\"description\":\"Benchmark isolated fixture\"}"};
                    if (!path.equals("sql-batch")) {
                        jdbc.update(insertSql(definition), args);
                        if (path.equals("sql-update")) jdbc.update("UPDATE " + dialect.tableName(definition.tableName()) +
                                " SET status=? WHERE tenant_id=? AND id=?", "Done", tenant, doc.getId());
                    }
                    else batch.add(args);
                }
                default -> throw new IllegalStateException("Unimplemented benchmark path");
            }
        }
        if (!batch.isEmpty()) jdbc.batchUpdate(insertSql(definition), batch);
        return new Result(path, count, "rows", System.nanoTime() - start);
    }

    @GetMapping("/read/{path}")
    @PreAuthorize("hasPermission('Project', 'READ')")
    @Transactional(readOnly = true)
    public Map<String, Object> read(@PathVariable String path, @RequestParam String name) {
        if (!Set.of("read-service", "read-db", "read-value", "read-sql").contains(path) ||
                name == null || !name.startsWith(PREFIX) || name.length() > 100)
            throw new IllegalArgumentException("Invalid fixed-fixture read path");
        String tenant = TenantContext.requireTenantId();
        var definition = registry.getRequired(RESOURCE);
        long started = System.nanoTime();
        String value = switch (path) {
            case "read-service" -> documents.getDocument(RESOURCE, name).orElseThrow().getName();
            case "read-db" -> db.getDocument(definition, name).orElseThrow().getName();
            case "read-value" -> db.getValue(definition, name, "project_name", String.class);
            case "read-sql" -> jdbc.queryForObject("SELECT project_name FROM " +
                    dialect.tableName(definition.tableName()) + " WHERE tenant_id=? AND name=?", String.class, tenant, name);
            default -> throw new IllegalArgumentException("Unknown read path");
        };
        return Map.of("path", path, "units", 1, "unit", "reads", "value", value,
                "executionNanos", System.nanoTime() - started);
    }

    // This SQL intentionally does NOT call BaobabDB's metadata statement builder.
    // The schema dependency is visible and fixed; no request controls identifiers, values or tenant.
    private String insertSql(BResourceDefinition definition) {
        return "INSERT INTO " + dialect.tableName(definition.tableName()) +
                " (id,name,tenant_id,owner,created_at,modified_at,created_by,modified_by,docstatus,version," +
                "project_name,status,start_date,additional_data) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?," +
                dialect.jsonParameter() + ")";
    }

    private GenericDocument fixture(String tenant) {
        var doc = new GenericDocument();
        doc.setResourceType(RESOURCE); doc.setId(UUID.randomUUID());
        doc.setName(PREFIX + doc.getId()); doc.setTenantId(tenant);
        String actor = TenantContext.requireCurrent().userId();
        doc.setOwner(actor); doc.setCreatedBy(actor); doc.setModifiedBy(actor);
        doc.setCreatedAt(Instant.now()); doc.setModifiedAt(doc.getCreatedAt());
        doc.setData(Map.of("project_name", doc.getName(), "status", "Planning", "start_date", LocalDate.of(2026, 1, 1),
                "description", "Benchmark isolated fixture"));
        return doc;
    }

    @GetMapping("/evidence")
    @PreAuthorize("hasPermission('Project', 'READ')")
    public Map<String, Object> evidence() {
        String table = dialect.tableName(registry.getRequired(RESOURCE).tableName());
        String tenant = TenantContext.requireTenantId();
        Long rows = jdbc.queryForObject("SELECT COUNT(*) FROM " + table +
                " WHERE tenant_id=? AND name LIKE ?", Long.class, tenant, PREFIX + "%");
        Long malformed = jdbc.queryForObject("SELECT COUNT(*) FROM " + table +
                " WHERE tenant_id=? AND name LIKE ? AND (project_name<>name OR status NOT IN ('Planning','Done')" +
                " OR start_date IS NULL OR owner IS NULL OR created_at IS NULL)", Long.class, tenant, PREFIX + "%");
        Long updated = jdbc.queryForObject("SELECT COUNT(*) FROM " + table +
                " WHERE tenant_id=? AND name LIKE ? AND status='Done'", Long.class, tenant, PREFIX + "%");
        Long versions = jdbc.queryForObject("SELECT COUNT(*) FROM " +
                dialect.tableName(registry.getRequired("Version").tableName()) +
                " WHERE tenant_id=? AND ref_doctype='Project'", Long.class, tenant);
        return Map.of("rows", rows, "malformedRows", malformed, "updatedRows", updated, "auditVersions", versions,
                "sql", BenchmarkSqlCounters.snapshot(), "jvm", Map.of(
                        "heapUsedBytes", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory(),
                        "heapMaxBytes", Runtime.getRuntime().maxMemory()));
    }
}
