package com.baobab.server.sso;

import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditEventRequest;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.audit.AuditOutcome;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.document.ConnectedApp;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.auth.BaobabSignIn;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Which applications people signed in to, and ending that. */
@RequiredArgsConstructor
public class AppSignIns {

    private final JdbcOperations jdbc;
    private final ConnectedAppService apps;
    private final AuditRecorder audit;
    private final SigningKeys keys;

    /** Apps one person's list shows at most; a person signed in to more sees the first ones by client. */
    static final int MOST_SHOWN = 200;

    /** The apps someone allowed or is signed in to (at most {@value #MOST_SHOWN}). */
    List<ConnectedApp> of(String tenant, String username) {
        return jdbc.queryForList("""
                        SELECT registered_client_id FROM (SELECT registered_client_id FROM oauth2_authorization_consent WHERE principal_name = ?
                        UNION SELECT registered_client_id FROM oauth2_authorization
                        WHERE principal_name = ? AND access_token_value IS NOT NULL) apps
                        ORDER BY registered_client_id FETCH FIRST %d ROWS ONLY""".formatted(MOST_SHOWN), String.class, username, username)
                .stream().filter(clientId -> tenant.equals(ConnectedAppService.workspaceOf(clientId)))
                .map(apps::byClientId).flatMap(Optional::stream)
                .sorted(java.util.Comparator.comparing(ConnectedApp::getAppName, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    /** What an app may use of someone's account now, by what they allowed and the tokens it holds. */
    Set<String> granted(ConnectedApp app, String username) {
        return jdbc.queryForList("""
                        SELECT authorities FROM oauth2_authorization_consent WHERE registered_client_id = ? AND principal_name = ?
                        UNION SELECT access_token_scopes FROM oauth2_authorization
                        WHERE registered_client_id = ? AND principal_name = ? AND access_token_scopes IS NOT NULL""", String.class,
                        app.getClientId(), username, app.getClientId(), username)
                .stream().flatMap(scopes -> Arrays.stream(scopes.split(",")))
                .map(scope -> scope.strip().replaceFirst("^SCOPE_", "")).collect(Collectors.toSet());
    }

    @Transactional
    public void withdraw(ConnectedApp app, String username) {
        jdbc.update("DELETE FROM oauth2_authorization WHERE registered_client_id = ? AND principal_name = ?", app.getClientId(), username);
        jdbc.update("DELETE FROM oauth2_authorization_consent WHERE registered_client_id = ? AND principal_name = ?", app.getClientId(), username);
        record(AuditFields.AUTH_APP_WITHDRAWN, app, ConnectedAppService.workspaceOf(app.getClientId()), username, AuditOutcome.COMPLETED);
    }

    @Transactional
    public void forget(String clientId) {
        jdbc.update("DELETE FROM oauth2_authorization WHERE registered_client_id = ?", clientId);
        jdbc.update("DELETE FROM oauth2_authorization_consent WHERE registered_client_id = ?", clientId);
    }

    /** A new password signs the person out of their applications too; what they allowed stays allowed. */
    @EventListener
    public void signOut(BaobabSignIn.SessionsEnded ended) {
        jdbc.queryForList("SELECT DISTINCT registered_client_id FROM oauth2_authorization WHERE principal_name = ?", String.class, ended.username())
                .stream().filter(clientId -> ended.tenant().equals(ConnectedAppService.workspaceOf(clientId)))
                .forEach(clientId -> jdbc.update("DELETE FROM oauth2_authorization WHERE registered_client_id = ? AND principal_name = ?",
                        clientId, ended.username()));
    }

    void record(String action, ConnectedApp app, String tenant, String username, AuditOutcome outcome) {
        TenantContext.runAs(new TenantExecution(tenant, username, Set.of(), false), () -> audit.record(AuditEventRequest.builder()
                .action(action).category(AuditCategory.SECURITY).outcome(outcome).source("sso")
                .referenceType(app == null ? null : BaobabConstants.Resources.CONNECTED_APP)
                .referenceId(app == null ? null : app.getId().toString())
                .referenceName(app == null ? null : app.getAppName()).build()));
    }

    @BaobabJob(schedule = "0 45 2 * * *", description = "Deletes finished sign-ins to connected apps a day after their last token expired.")
    public void removeExpired() {
        Timestamp dayAgo = Timestamp.from(Instant.now().minus(Duration.ofDays(1)));
        // A thousand at a time, each its own short statement, so a large backlog never holds one long lock or one huge
        // transaction; it stops when none are left.
        int removed;
        do {
            removed = jdbc.update("""
                    DELETE FROM oauth2_authorization WHERE id IN (SELECT id FROM oauth2_authorization WHERE created_at < ?
                    AND COALESCE(refresh_token_expires_at, access_token_expires_at, authorization_code_expires_at, created_at) < ?
                    FETCH FIRST %d ROWS ONLY)""".formatted(EXPIRED_PAGE), dayAgo, dayAgo);
        } while (removed >= EXPIRED_PAGE);
        keys.removeOld();
    }

    /** Expired sign-ins removed per statement. */
    static final int EXPIRED_PAGE = 1000;
}
