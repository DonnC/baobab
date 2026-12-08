package com.baobab.server.secrets;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.generator.BaobabMigrationService;
import com.baobab.core.security.BaobabSecretKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Records which keys this database's secrets use (ids only, when a key first encrypts a stored value), refuses to
 * start when the database needs a key this server does not have, and otherwise creates the site key on first start.
 * Failing here, before any request, is safer than failing on the first secret someone opens.
 */
@Component
@Order(216)
public class SecretKeyCheck implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SecretKeyCheck.class);
    private final JdbcTemplate jdbc;
    private final BaobabSecretKeys keys;
    private final Set<String> recorded = ConcurrentHashMap.newKeySet();

    public SecretKeyCheck(JdbcTemplate jdbc, BaobabSecretKeys keys) {
        this.jdbc = jdbc;
        this.keys = keys;
    }

    @Override
    public void run(ApplicationArguments args) {
        new BaobabMigrationService(jdbc.getDataSource()).executeClasspathMigrationIfChanged("framework:secret-keys",
                "com/baobab/core/security/secret-keys-changelog.xml", getClass().getClassLoader());
        List<String> used = jdbc.queryForList("SELECT key_id FROM baobab_secret_key", String.class);
        List<String> missing = used.stream().filter(id -> keys.find(id).isEmpty()).toList();
        if (!missing.isEmpty()) {
            // Never create a new key here: this server would then write values the others cannot read.
            throw new BaobabConfigurationException("This database has secrets encrypted with key " + String.join(", ", missing)
                    + ", which this server does not have in " + keys.describe() + ". Restore the backup that holds it, or copy "
                    + "the key folder from a server of this site, then start again.");
        }
        recorded.addAll(used);
        if (keys.current().isEmpty()) {
            keys.provision().ifPresent(key -> log.info("Created site key {} in {}. Backups include it.", key.id(), keys.describe()));
        }
    }

    /** Called in the transaction that stores the value, so the id is recorded exactly when data needs the key. */
    public void keyUsed(String keyId) {
        if (recorded.contains(keyId)) return;
        jdbc.update("INSERT INTO baobab_secret_key (key_id, first_used_at) VALUES (?, ?) ON CONFLICT DO NOTHING",
                keyId, Timestamp.from(Instant.now()));
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            recorded.add(keyId);
            return;
        }
        // A rolled-back save leaves nothing that needs the key, so it is remembered only once committed.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                recorded.add(keyId);
            }
        });
    }
}
