package com.baobab.core.importing;

import com.baobab.core.generator.BaobabMigrationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.function.Function;

/** Internal state: never registered with generic document CRUD. Locks fence each row transaction. */
@Component
public class ImportStore {
    public final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    public ImportStore(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc; this.transactions = new TransactionTemplate(manager);
        new BaobabMigrationService(jdbc.getDataSource()).executeClasspathMigrationIfChanged("framework:imports",
            "com/baobab/core/importing/import-changelog.xml", ImportStore.class.getClassLoader());
        new BaobabMigrationService(jdbc.getDataSource()).executeClasspathMigrationIfChanged("framework:import-jobs",
            "com/baobab/core/importing/import-jobs-changelog.xml", ImportStore.class.getClassLoader());
    }
    public List<Map<String,Object>> query(String sql, Object... args) {
        return jdbc.queryForList(sql,args).stream().map(row -> {
            Map<String,Object> normalized = new LinkedHashMap<>();
            row.forEach((key,value)->normalized.put(key.toLowerCase(Locale.ROOT),value));
            return normalized;
        }).toList();
    }
    public Map<String,Object> run(String id) {
        var rows = jdbc.queryForList("SELECT * FROM baobab_import_run WHERE id = ?", id);
        return rows.isEmpty() ? null : rows.get(0);
    }
    public <T> T locked(String id, Function<Map<String,Object>,T> work) {
        return transactions.execute(status -> {
            var rows = jdbc.queryForList("SELECT * FROM baobab_import_run WHERE id = ? FOR UPDATE", id);
            return rows.isEmpty() ? null : work.apply(rows.get(0));
        });
    }
    public void state(String id, String state, String error) {
        jdbc.update("UPDATE baobab_import_run SET state=?, error_message=? WHERE id=?", state, error, id);
    }
}
