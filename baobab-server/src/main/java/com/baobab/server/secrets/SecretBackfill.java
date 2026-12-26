package com.baobab.server.secrets;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.utils.BaobabJsonUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Encrypts plain values left in Secret fields: values written before a field became Secret, the copy a type change
 * moves to a {@code __del_<stamp>_<field>} column (wiped afterwards), JSON-stored values, and table rows in the child
 * table (the stale copy older saves kept in the parent's JSON is removed).
 * Runs once per field; {@code baobab_secret_backfill} records what is done.
 */
@Component
public class SecretBackfill {
    private static final Logger log = LoggerFactory.getLogger(SecretBackfill.class);

    private final JdbcTemplate jdbc;
    private final BResourceRegistry registry;
    private final BaobabSecrets secrets;
    private final BaobabSqlDialect dialect;
    private final TransactionTemplate transactions;
    private final org.springframework.beans.factory.ObjectProvider<AuthoredTableRows> authoredTables;

    public SecretBackfill(JdbcTemplate jdbc, BResourceRegistry registry, BaobabSecrets secrets,
                          BaobabListQueryPlanner planner, PlatformTransactionManager transactions,
                          org.springframework.beans.factory.ObjectProvider<AuthoredTableRows> authoredTables) {
        this.authoredTables = authoredTables;
        this.jdbc = jdbc;
        this.registry = registry;
        this.secrets = secrets;
        this.dialect = planner.sqlDialect();
        this.transactions = new TransactionTemplate(transactions);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        run();
    }

    public void run() {
        // Rows of form-builder tables still in their parent's JSON move to the child table first, so they get sealed.
        AuthoredTableRows tables = authoredTables.getIfAvailable();
        if (tables != null) tables.run();
        Set<String> done = new TreeSet<>(jdbc.queryForList(
                "SELECT document_type || '/' || fieldname FROM baobab_secret_backfill", String.class));
        Set<String> childTypes = new TreeSet<>();
        registry.listAll().forEach(definition -> definition.fields().stream()
                .filter(field -> field.fieldtype() == BFieldType.TABLE && field.options() != null)
                .forEach(field -> childTypes.add(field.options())));
        for (BResourceDefinition definition : registry.listAll()) {
            if (definition.tableName() == null || definition.tableName().isBlank()) continue;
            // Rows of a table field are encrypted for their parent record, below.
            if (childTypes.contains(definition.resourceName())) continue;
            for (BFieldDefinition field : definition.fields()) {
                if (field.fieldtype() == BFieldType.SECRET) {
                    once(done, definition, field.fieldname(), () -> sealField(definition, field));
                } else if (field.fieldtype() == BFieldType.TABLE && field.options() != null) {
                    registry.find(field.options()).ifPresent(child -> child.fields().stream()
                            .filter(column -> column.fieldtype() == BFieldType.SECRET)
                            .forEach(column -> once(done, definition, field.fieldname() + "." + column.fieldname(),
                                    () -> sealRows(definition, field.fieldname(), child, column))));
                }
            }
        }
    }

    private void once(Set<String> done, BResourceDefinition definition, String field, Runnable work) {
        if (done.contains(definition.resourceName() + "/" + field)) return;
        transactions.executeWithoutResult(status -> {
            work.run();
            jdbc.update("INSERT INTO baobab_secret_backfill (document_type, fieldname, done_at) VALUES (?, ?, ?)",
                    definition.resourceName(), field, Timestamp.from(Instant.now()));
        });
    }

    private void sealField(BResourceDefinition definition, BFieldDefinition field) {
        String table = dialect.tableName(definition.tableName());
        if (field.storage() == FieldStorage.PHYSICAL) {
            String column = column(field.fieldname());
            jdbc.query("SELECT id, tenant_id, " + column + " FROM " + table + " WHERE " + column + " IS NOT NULL", row -> {
                String value = row.getString(3);
                if (value.isEmpty() || BaobabSecrets.isSealed(value)) return;
                jdbc.update("UPDATE " + table + " SET " + column + " = ? WHERE id = ?",
                        seal(value, row.getString(2), definition.resourceName(), row.getObject(1), field.fieldname()), row.getObject(1));
            });
            for (String retired : retiredColumns(definition.tableName(), field.fieldname())) {
                String old = column(retired);
                jdbc.query("SELECT id, tenant_id, " + old + " FROM " + table + " WHERE " + old + " IS NOT NULL AND " + column + " IS NULL", row -> {
                    String value = row.getString(3);
                    if (value.isEmpty()) return;
                    jdbc.update("UPDATE " + table + " SET " + column + " = ? WHERE id = ?",
                            BaobabSecrets.isSealed(value) ? value : seal(value, row.getString(2), definition.resourceName(), row.getObject(1), field.fieldname()),
                            row.getObject(1));
                });
                int wiped = jdbc.update("UPDATE " + table + " SET " + old + " = NULL WHERE " + old + " IS NOT NULL");
                if (wiped > 0) log.info("Encrypted and removed {} plain values of {}.{} left by a type change", wiped, definition.resourceName(), field.fieldname());
            }
        } else {
            rewriteJson(definition, data -> {
                Object value = data.get(field.fieldname());
                if (!(value instanceof String text) || text.isEmpty() || BaobabSecrets.isSealed(text)) return false;
                data.put(field.fieldname(), seal(text, (String) data.get("__tenant"), definition.resourceName(), data.get("__id"), field.fieldname()));
                return true;
            });
        }
    }

    /** Rows live in the child type's table and are bound to their parent record and {@code table.column}. */
    private void sealRows(BResourceDefinition parent, String tableField, BResourceDefinition child, BFieldDefinition column) {
        // Older saves also kept a copy of the rows in the parent's JSON; the child table is the record.
        rewriteJson(parent, data -> data.remove(tableField) != null);
        if (child.tableName() == null || child.tableName().isBlank()) return;
        String table = dialect.tableName(child.tableName());
        String bound = tableField + "." + column.fieldname();
        String scope = " WHERE parenttype = ? AND parentfield = ?";
        if (column.storage() == FieldStorage.PHYSICAL) {
            String name = column(column.fieldname());
            jdbc.query("SELECT id, tenant_id, parent_id, " + name + " FROM " + table + scope + " AND " + name + " IS NOT NULL", row -> {
                String value = row.getString(4);
                if (value.isEmpty() || BaobabSecrets.isSealed(value)) return;
                jdbc.update("UPDATE " + table + " SET " + name + " = ? WHERE id = ?",
                        seal(value, row.getString(2), parent.resourceName(), row.getObject(3), bound), row.getObject(1));
            }, parent.resourceName(), tableField);
            return;
        }
        jdbc.query("SELECT id, tenant_id, parent_id, additional_data FROM " + table + scope, row -> {
            String json = BaobabJsonUtils.columnText(row.getObject(4));
            if (json == null || json.isBlank()) return;
            Map<String, Object> data = BaobabJsonUtils.toMap(json);
            if (!(data.get(column.fieldname()) instanceof String text) || text.isEmpty() || BaobabSecrets.isSealed(text)) return;
            data.put(column.fieldname(), seal(text, row.getString(2), parent.resourceName(), row.getObject(3), bound));
            jdbc.update("UPDATE " + table + " SET additional_data = " + dialect.jsonParameter() + " WHERE id = ?",
                    BaobabJsonUtils.toJson(data), row.getObject(1));
        }, parent.resourceName(), tableField);
    }

    private interface JsonChange { boolean apply(Map<String, Object> data); }

    private void rewriteJson(BResourceDefinition definition, JsonChange change) {
        String table = dialect.tableName(definition.tableName());
        jdbc.query("SELECT id, tenant_id, additional_data FROM " + table, row -> {
            String json = BaobabJsonUtils.columnText(row.getObject(3));
            if (json == null || json.isBlank()) return;
            Map<String, Object> data = BaobabJsonUtils.toMap(json);
            data.put("__id", row.getObject(1));
            data.put("__tenant", row.getString(2));
            if (!change.apply(data)) return;
            data.remove("__id");
            data.remove("__tenant");
            jdbc.update("UPDATE " + table + " SET additional_data = " + dialect.jsonParameter() + " WHERE id = ?",
                    BaobabJsonUtils.toJson(data), row.getObject(1));
        });
    }

    private String seal(String value, String tenant, String documentType, Object id, String field) {
        if (!secrets.available()) {
            throw new BaobabConfigurationException("Plain values are waiting to be encrypted in " + documentType + "." + field
                    + ". The site has no key to encrypt them with.");
        }
        return secrets.seal(value, tenant, documentType, id, field);
    }

    /** Columns a type change set aside for {@code field}: {@code __del_<stamp>_<field>}, in any letter case. */
    private List<String> retiredColumns(String table, String field) {
        return jdbc.execute((Connection connection) -> {
            List<String> found = new ArrayList<>();
            for (String name : List.of(table, table.toUpperCase(Locale.ROOT), table.toLowerCase(Locale.ROOT))) {
                try (ResultSet columns = connection.getMetaData().getColumns(null, null, name, null)) {
                    while (columns.next()) {
                        String column = columns.getString("COLUMN_NAME");
                        String lower = column.toLowerCase(Locale.ROOT);
                        if (lower.startsWith("__del_") && lower.endsWith("_" + field.toLowerCase(Locale.ROOT)) && !found.contains(lower)) found.add(lower);
                    }
                }
                if (!found.isEmpty()) break;
            }
            return found;
        });
    }

    private String column(String name) {
        if (!name.matches("[A-Za-z_][A-Za-z0-9_]*")) throw new BaobabConfigurationException("Invalid column " + name);
        return dialect == BaobabSqlDialect.POSTGRESQL ? "\"" + name.toLowerCase(Locale.ROOT) + "\"" : name;
    }
}
