package com.baobab.server.auth;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.function.Supplier;

/** Infrastructure tables, deliberately separate from editable business documents. H2/PostgreSQL SQL. */
public final class SharedAuthenticationDatabase {
    final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    public SharedAuthenticationDatabase(JdbcTemplate template) {
        this.jdbc = new JdbcTemplate(java.util.Objects.requireNonNull(template.getDataSource()));
        jdbc.setQueryTimeout(5);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(template.getDataSource()));
        transactions.setTimeout(5);
        jdbc.execute("CREATE TABLE IF NOT EXISTS baobab_auth_lock (id INTEGER PRIMARY KEY)");
        for (int id : new int[]{1, 2}) {
            try { jdbc.update("INSERT INTO baobab_auth_lock(id) VALUES (?)", id); }
            catch (DuplicateKeyException ignored) { /* another replica already initialized this lock */ }
        }
        jdbc.execute("CREATE TABLE IF NOT EXISTS baobab_auth_sessions (token_hash VARCHAR(64) PRIMARY KEY, tenant_id VARCHAR(100) NOT NULL, identity_json TEXT NOT NULL, expires_at BIGINT NOT NULL, absolute_expires_at BIGINT NOT NULL)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS baobab_auth_sessions_expiry ON baobab_auth_sessions(expires_at)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS baobab_auth_rate_limits (bucket_hash VARCHAR(64) PRIMARY KEY, attempts INTEGER NOT NULL, expires_at BIGINT NOT NULL)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS baobab_auth_rate_expiry ON baobab_auth_rate_limits(expires_at)");
    }
    <T> T locked(int lock, Supplier<T> action) {
        return transactions.execute(status -> {
            jdbc.queryForObject("SELECT id FROM baobab_auth_lock WHERE id = ? FOR UPDATE", Integer.class, lock);
            return action.get();
        });
    }
}
