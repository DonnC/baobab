package com.baobab.server.sso;

import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditEventRequest;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.audit.AuditOutcome;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.document.ConnectedApp;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.auth.BaobabSignIn;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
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
    private final SsoPeople people;
    private final SignOutNotices notices;
    private final ObjectProvider<OAuth2AuthorizationService> authorizations;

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
                .sorted(Comparator.comparing(ConnectedApp::getAppName, String.CASE_INSENSITIVE_ORDER)).toList();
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
        List<String> told = subjects(app, List.of(username));
        jdbc.update("DELETE FROM oauth2_authorization WHERE registered_client_id = ? AND principal_name = ?", app.getClientId(), username);
        jdbc.update("DELETE FROM oauth2_authorization_consent WHERE registered_client_id = ? AND principal_name = ?", app.getClientId(), username);
        record(AuditFields.AUTH_APP_WITHDRAWN, app, ConnectedAppService.workspaceOf(app.getClientId()), username, AuditOutcome.COMPLETED);
        notify(app, told);
    }

    /** People signed out per statement when an app's sign-ins all end. */
    static final int END_PAGE = 500;

    /**
     * Ends every sign-in and token of {@code app}, a page of people at a time; what they allowed stays allowed. Each
     * person is reported to the app's Sign-out Notice Address, if it has one.
     */
    public int endAll(ConnectedApp app) {
        int ended = 0;
        String after = "";
        while (true) {
            List<String> page = jdbc.queryForList("""
                    SELECT DISTINCT principal_name FROM oauth2_authorization WHERE registered_client_id = ? AND principal_name > ?
                    ORDER BY principal_name FETCH FIRST %d ROWS ONLY""".formatted(END_PAGE), String.class, app.getClientId(), after);
            if (page.isEmpty()) break;
            List<String> told = subjects(app, page);
            jdbc.update("DELETE FROM oauth2_authorization WHERE registered_client_id = ? AND principal_name IN ("
                    + String.join(",", Collections.nCopies(page.size(), "?")) + ")",
                    Stream.concat(Stream.of(app.getClientId()), page.stream()).toArray());
            notify(app, told);
            ended += page.size();
            after = page.getLast();
            if (page.size() < END_PAGE) break;
        }
        // The tokens that were never tied to a person (the app's own) end too.
        jdbc.update("DELETE FROM oauth2_authorization WHERE registered_client_id = ?", app.getClientId());
        record(AuditFields.AUTH_APP_SIGN_INS_ENDED, app, ConnectedAppService.workspaceOf(app.getClientId()),
                TenantContext.current().map(TenantExecution::userId).orElse("system"), AuditOutcome.COMPLETED);
        return ended;
    }

    private void notify(ConnectedApp app, List<String> subjects) {
        if (notices != null && !subjects.isEmpty()) notices.send(app, subjects);
    }

    /**
     * The ids the app knows these people by (their tokens' subject), read from their sign-ins before those are removed;
     * nothing when the app has no Sign-out Notice Address.
     */
    private List<String> subjects(ConnectedApp app, List<String> usernames) {
        var stored = authorizations == null ? null : authorizations.getIfAvailable();
        if (app.signOutNoticeAddress() == null || stored == null || usernames.isEmpty()) return List.of();
        List<Object> args = new ArrayList<>();
        args.add(app.getClientId());
        args.addAll(usernames);
        return jdbc.queryForList("SELECT id FROM oauth2_authorization WHERE registered_client_id = ? AND principal_name IN ("
                        + String.join(",", Collections.nCopies(usernames.size(), "?")) + ")", String.class, args.toArray())
                .stream().map(stored::findById).filter(Objects::nonNull)
                .map(found -> people.read(found.getAttribute(Principal.class.getName())))
                .filter(Objects::nonNull).map(BaobabAuthenticatedUser::id).distinct().toList();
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
                .forEach(clientId -> {
                    ConnectedApp app = apps.byClientId(clientId).orElse(null);
                    List<String> told = app == null ? List.of() : subjects(app, List.of(ended.username()));
                    jdbc.update("DELETE FROM oauth2_authorization WHERE registered_client_id = ? AND principal_name = ?",
                            clientId, ended.username());
                    if (app != null) notify(app, told);
                });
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
