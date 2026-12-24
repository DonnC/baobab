package com.baobab.server.auth;

import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Objects;

/**
 * When a User is deleted, everything that let them sign in goes with them: their Baobab password, their directory
 * link and their open sessions. A new account with the same email starts clean and never inherits the old password.
 * (API credentials live on the User record and are deleted with it.)
 */
@Component
public class DeletedUsers {
    private final JdbcTemplate jdbc;
    private final ObjectProvider<BaobabSignIn> signIn;

    public DeletedUsers(JdbcTemplate jdbc, ObjectProvider<BaobabSignIn> signIn) {
        this.jdbc = jdbc;
        this.signIn = signIn;
    }

    @BaobabHook(resource = "User", event = HookEvent.AFTER_DELETE)
    public void userDeleted(HookContext context) {
        var user = context.document() != null ? context.document() : context.oldDocument();
        if (user == null || context.tenantId() == null) return;
        String email = Objects.toString(user.fieldValue("email"), Objects.toString(user.getName(), "")).strip().toLowerCase(Locale.ROOT);
        if (email.isBlank()) return;
        forget("DELETE FROM baobab_auth_credentials WHERE tenant_id = ? AND user_name = ?", context.tenantId(), email);
        if (user.getId() != null)
            forget("DELETE FROM baobab_user_identity WHERE tenant_id = ? AND user_id = ?", context.tenantId(), user.getId());
        var sessions = signIn.getIfAvailable();
        if (sessions != null) sessions.endSessions(context.tenantId(), email, null);
    }

    private void forget(String sql, Object... args) {
        try { jdbc.update(sql, args); }
        catch (org.springframework.jdbc.BadSqlGrammarException tableNotUsedHere) { /* that sign-in method is not set up */ }
    }
}
