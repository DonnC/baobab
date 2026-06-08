package com.baobab.core.naming;

import com.baobab.core.exception.BaobabPersistenceException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.concurrent.atomic.AtomicBoolean;

public class JdbcSequenceValueStore implements SequenceValueStore {

    private static final String TABLE_NAME = "tabNamingSequence";

    private final JdbcTemplate jdbcTemplate;
    private final AtomicBoolean schemaReady = new AtomicBoolean(false);

    public JdbcSequenceValueStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public long nextValue(SequenceScope scope) {
        ensureSchema();
        SequenceScope normalized = normalize(scope);
        while (true) {
            int updated = jdbcTemplate.update(
                    "UPDATE " + TABLE_NAME + " SET next_value = next_value + 1, modified_at = CURRENT_TIMESTAMP "
                            + "WHERE tenant_id = ? AND resource_name = ? AND resolved_prefix = ? AND digits = ?",
                    normalized.tenantId(),
                    normalized.resourceName(),
                    normalized.resolvedPrefix(),
                    normalized.digits());
            if (updated > 0) {
                Long value = jdbcTemplate.queryForObject(
                        "SELECT next_value FROM " + TABLE_NAME
                                + " WHERE tenant_id = ? AND resource_name = ? AND resolved_prefix = ? AND digits = ?",
                        Long.class,
                        normalized.tenantId(),
                        normalized.resourceName(),
                        normalized.resolvedPrefix(),
                        normalized.digits());
                if (value == null) {
                    throw new BaobabPersistenceException("Sequence row disappeared during update");
                }
                return value;
            }
            try {
                jdbcTemplate.update(
                        "INSERT INTO " + TABLE_NAME
                                + " (tenant_id, resource_name, resolved_prefix, digits, next_value, modified_at) "
                                + "VALUES (?, ?, ?, ?, ?, CURRENT_TIMESTAMP)",
                        normalized.tenantId(),
                        normalized.resourceName(),
                        normalized.resolvedPrefix(),
                        normalized.digits(),
                        1L);
                return 1L;
            } catch (DuplicateKeyException ignored) {
                // Another writer created the row first; retry the increment path.
            } catch (Exception exception) {
                throw new BaobabPersistenceException("Failed to persist naming sequence", exception);
            }
        }
    }

    private SequenceScope normalize(SequenceScope scope) {
        return SequenceScope.builder()
                .tenantId(scope.tenantId() == null ? "" : scope.tenantId())
                .resourceName(scope.resourceName())
                .resolvedPrefix(scope.resolvedPrefix())
                .digits(scope.digits())
                .build();
    }

    private void ensureSchema() {
        if (schemaReady.compareAndSet(false, true)) {
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS tabNamingSequence (
                        tenant_id VARCHAR(140) NOT NULL,
                        resource_name VARCHAR(140) NOT NULL,
                        resolved_prefix VARCHAR(255) NOT NULL,
                        digits INTEGER NOT NULL,
                        next_value BIGINT NOT NULL,
                        modified_at TIMESTAMP WITH TIME ZONE NOT NULL,
                        PRIMARY KEY (tenant_id, resource_name, resolved_prefix, digits)
                    )
                    """);
        }
    }
}
