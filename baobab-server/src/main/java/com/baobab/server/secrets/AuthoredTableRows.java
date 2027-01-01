package com.baobab.server.secrets;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabJsonUtils;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tables made in the form builder were once stored as text: their rows sat in the parent record's JSON, outside the
 * child type's table, so Secret columns were never sealed and hidden columns never hidden. They are now real tables.
 * This moves rows still in a parent's JSON into the child table, once, before Secret fields are sealed, and removes
 * the table's old values from Version history when its rows have Secret columns.
 */
@Component
class AuthoredTableRows {
    private static final Logger log = LoggerFactory.getLogger(AuthoredTableRows.class);

    private final JdbcTemplate jdbc;
    private final BResourceRegistry registry;
    private final BaobabDB db;
    private final DocumentService<BaobabDocument> documents;
    private final BaobabSqlDialect dialect;
    private final TransactionTemplate transactions;

    AuthoredTableRows(JdbcTemplate jdbc, BResourceRegistry registry, BaobabDB db, DocumentService<BaobabDocument> documents,
                      BaobabListQueryPlanner planner, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.registry = registry;
        this.db = db;
        this.documents = documents;
        this.dialect = planner.sqlDialect();
        this.transactions = new TransactionTemplate(transactions);
    }

    /** Ledger names start with this, beside the Secret clean-up's field names in {@code baobab_secret_backfill}. */
    private static final String LEDGER_PREFIX = "table:";

    /**
     * Each table field is checked once and recorded in {@code baobab_secret_backfill}, so later starts read nothing
     * but that small ledger, however large the tables are.
     */
    void run() {
        Set<String> done = new HashSet<>(jdbc.queryForList(
                "SELECT document_type || '/' || fieldname FROM baobab_secret_backfill WHERE fieldname LIKE ?", String.class, LEDGER_PREFIX + "%"));
        for (BResourceDefinition parent : registry.listAll()) {
            if (parent.tableName() == null || parent.tableName().isBlank()) continue;
            for (BFieldDefinition field : parent.fields()) {
                if (field.fieldtype() != BFieldType.TABLE || field.options() == null) continue;
                if (done.contains(parent.resourceName() + "/" + LEDGER_PREFIX + field.fieldname())) continue;
                registry.find(field.options()).filter(child -> child.tableName() != null && !child.tableName().isBlank())
                        .ifPresent(child -> {
                            move(parent, field, child);
                            jdbc.update("INSERT INTO baobab_secret_backfill (document_type, fieldname, done_at) VALUES (?, ?, ?)",
                                    parent.resourceName(), LEDGER_PREFIX + field.fieldname(), Timestamp.from(Instant.now()));
                        });
            }
        }
    }

    private void move(BResourceDefinition parent, BFieldDefinition field, BResourceDefinition child) {
        String parentTable = dialect.tableName(parent.tableName());
        String childTable = dialect.tableName(child.tableName());
        List<Object[]> pending = new ArrayList<>();
        jdbc.query("SELECT id, tenant_id, additional_data FROM " + parentTable, row -> {
            String json = BaobabJsonUtils.columnText(row.getObject(3));
            if (json == null || !json.contains("\"" + field.fieldname() + "\"")) return;
            Object rows = BaobabJsonUtils.toMap(json).get(field.fieldname());
            if (rows instanceof List<?> list && !list.isEmpty()) pending.add(new Object[] {row.getObject(1), row.getString(2), list});
        });
        int moved = 0;
        for (Object[] item : pending) {
            Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM " + childTable
                    + " WHERE parent_id = ? AND parenttype = ? AND parentfield = ?", Integer.class, item[0], parent.resourceName(), field.fieldname());
            if (existing != null && existing > 0) continue;
            UUID id = item[0] instanceof UUID uuid ? uuid : UUID.fromString(item[0].toString());
            String tenant = (String) item[1];
            List<?> rows = (List<?>) item[2];
            TenantContext.runAs(TenantContext.system(tenant), () -> transactions.executeWithoutResult(status ->
                    db.getDocumentById(parent, id).ifPresent(document -> {
                        List<BaobabDocument> children = new ArrayList<>();
                        for (Object row : rows) {
                            if (!(row instanceof Map<?, ?> map)) continue;
                            Map<String, Object> values = new LinkedHashMap<>();
                            map.forEach((key, value) -> values.put(String.valueOf(key), value));
                            values.remove("id");
                            BaobabDocument line = documents.hydrateDocument(child.resourceName(), new GenericDocument(), values);
                            line.setTenantId(tenant);
                            children.add(line);
                        }
                        document.getAdditionalData().put(field.fieldname(), children);
                        db.save(parent, document);
                    })));
            moved++;
        }
        if (moved > 0) log.info("Moved the {} rows of {} records into {}", field.fieldname(), moved, child.resourceName());
        if (child.fields().stream().anyMatch(column -> column.fieldtype() == BFieldType.SECRET)) scrubHistory(parent, field);
    }

    /** Version history kept the table's rows, Secret values included; drop that field from the stored changes. */
    private void scrubHistory(BResourceDefinition parent, BFieldDefinition field) {
        registry.find("Version").filter(version -> version.tableName() != null).ifPresent(version -> {
            String table = dialect.tableName(version.tableName());
            String key = "\"" + field.fieldname() + "\"";
            List<Object[]> dirty = new ArrayList<>();
            jdbc.query("SELECT id, additional_data FROM " + table, row -> {
                String json = BaobabJsonUtils.columnText(row.getObject(2));
                if (json != null && json.contains(key) && json.contains(parent.resourceName())) dirty.add(new Object[] {row.getObject(1), json});
            });
            int scrubbed = 0;
            for (Object[] item : dirty) {
                Map<String, Object> data = BaobabJsonUtils.toMap((String) item[1]);
                if (!parent.resourceName().equals(data.get("ref_type"))) continue;
                if (!(data.get("changes") instanceof Map<?, ?> || data.get("changes") instanceof String)) continue;
                Object changes = data.get("changes");
                Map<String, Object> parsed = changes instanceof String text ? BaobabJsonUtils.toMap(text) : castMap(changes);
                if (!scrub(parsed, field.fieldname())) continue;
                data.put("changes", changes instanceof String ? BaobabJsonUtils.toJson(parsed) : parsed);
                jdbc.update("UPDATE " + table + " SET additional_data = " + dialect.jsonParameter() + " WHERE id = ?",
                        BaobabJsonUtils.toJson(data), item[0]);
                scrubbed++;
            }
            if (scrubbed > 0) log.info("Removed {} rows from {} history entries of {}", field.fieldname(), scrubbed, parent.resourceName());
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return new LinkedHashMap<>((Map<String, Object>) value);
    }

    /** Removes the field wherever the change format keeps it: at the top, or under added/changed/removed lists. */
    private static boolean scrub(Map<String, Object> changes, String field) {
        boolean changed = changes.remove(field) != null;
        for (Object value : changes.values()) {
            if (value instanceof Map<?, ?> nested) changed |= castMap(nested).containsKey(field) && ((Map<?, ?>) nested).remove(field) != null;
            if (value instanceof List<?> list) {
                List<Object> kept = new ArrayList<>();
                for (Object entry : list) {
                    if (entry instanceof List<?> pair && !pair.isEmpty() && field.equals(String.valueOf(pair.get(0)))) { changed = true; continue; }
                    if (entry instanceof Map<?, ?> map && field.equals(String.valueOf(map.get("fieldname")))) { changed = true; continue; }
                    kept.add(entry);
                }
                if (kept.size() != list.size()) ((List<Object>) list).retainAll(kept);
            }
        }
        return changed;
    }
}
