package com.baobab.server.security;

import com.baobab.core.audit.AuditFields;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityPosture;
import com.baobab.core.security.BaobabSecurityPostureReader;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabTimeUtils;
import com.baobab.server.auth.AdSettings;
import com.baobab.server.auth.BaobabSessionProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Reads {@link BaobabSecurityPosture}: a few settings and three counts, each one indexed query. Settings are read as
 * the server runs them; nothing secret is read or returned.
 */
@Service
public class SecurityPosture implements BaobabSecurityPostureReader {

    private final Environment environment;
    private final BaobabSecurityService security;
    private final BaobabDB db;
    private final JdbcTemplate jdbc;
    private final ObjectProvider<AdSettings> directory;
    private final ObjectProvider<BaobabSessionProperties> sessions;
    private final BResourceRegistry registry;

    public SecurityPosture(Environment environment, BaobabSecurityService security, BaobabDB db, JdbcTemplate jdbc,
                           ObjectProvider<AdSettings> directory, ObjectProvider<BaobabSessionProperties> sessions,
                           BResourceRegistry registry) {
        this.registry = registry;
        this.environment = environment;
        this.security = security;
        this.db = db;
        this.jdbc = jdbc;
        this.directory = directory;
        this.sessions = sessions;
    }

    @Override
    public BaobabSecurityPosture read() {
        requireManager();
        String tenant = TenantContext.requireTenantId();
        AdSettings ad = directory.getIfAvailable();
        boolean directoryOn = ad != null && Boolean.parseBoolean(ad.running("enabled"));
        String url = ad == null ? "" : String.valueOf(ad.running("url")).toLowerCase(Locale.ROOT);
        BaobabSessionProperties session = sessions.getIfAvailable();
        return new BaobabSecurityPosture(
                Math.max(8, environment.getProperty("baobab.security.password.min-length", Integer.class, 12)),
                environment.getProperty("baobab.security.login-rate-limit.account-attempts", Integer.class, 10),
                environment.getProperty("baobab.security.login-rate-limit.address-attempts", Integer.class, 60),
                Duration.ofSeconds(environment.getProperty("baobab.security.login-rate-limit.window-seconds", Long.class, 60L)),
                session == null ? Duration.ofHours(12) : session.maxLifetime(),
                environment.getProperty("baobab.security.development-actor-auth-enabled", Boolean.class, false),
                environment.getProperty("baobab.security.seed-demo-users", Boolean.class, false),
                directoryOn, directoryOn && url.startsWith("ldaps://"),
                siteKeyRotatedAt(), systemManagers(tenant), apiCredentials(tenant), Instant.now());
    }

    private Instant siteKeyRotatedAt() {
        List<Object> found = jdbc.queryForList("SELECT MAX(" + AuditFields.OCCURRED_AT + ") FROM "
                + db.table(BaobabConstants.Resources.AUDIT_EVENT) + " WHERE " + AuditFields.ACTION + " = ?",
                Object.class, AuditFields.SITE_KEY_ROTATED);
        return found.isEmpty() ? null : BaobabTimeUtils.toInstant(found.getFirst());
    }

    private long systemManagers(String tenant) {
        List<Object> roles = jdbc.queryForList("SELECT id FROM " + db.table(BaobabConstants.Resources.ROLE)
                + " WHERE tenant_id = ? AND role_name = ?", Object.class, tenant, BaobabSecurityService.ROLE_SYSTEM_MANAGER);
        if (roles.isEmpty()) return 0;
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table(BaobabConstants.Resources.USER) + " WHERE tenant_id = ?"
                + " AND (enabled IS NULL OR enabled = TRUE) AND (status IS NULL OR status <> 'Disabled')"
                + " AND (primary_role = ? OR id IN (SELECT parent_id FROM " + db.table(BaobabConstants.Resources.USER_ROLE_ASSIGNMENT)
                + " WHERE role = ? AND parenttype = 'User'))", Long.class, tenant, roles.getFirst(), roles.getFirst());
        return count == null ? 0 : count;
    }

    /** Users with an API secret; the hash is kept with the user's other details, so the planner reads it. */
    private long apiCredentials(String tenant) {
        return db.countMatching(registry.getRequired(BaobabConstants.Resources.USER), List.of(
                new FilterCriterion("client_secret_hash", SqlFilterOperator.NE, "")));
    }

    /** Site-wide settings show here, so only the main workspace's System Managers (or server code) read them. */
    private void requireManager() {
        var snapshot = security.currentSnapshot();
        if (snapshot.systemMode()) return;
        if (!snapshot.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)
                || !BaobabConstants.DEFAULT_TENANT.equals(TenantContext.requireTenantId())) {
            throw new BaobabPermissionDeniedException("Only a System Manager of the main workspace can read the security settings.");
        }
    }
}
