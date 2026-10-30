package com.baobab.core.security;

/**
 * Sets and changes passwords for the identities an app authenticates itself. Baobab's local
 * accounts provide one; an app whose users sign in elsewhere (a directory, an identity server)
 * registers none, and the password endpoints then answer that passwords are managed elsewhere.
 *
 * <p>Implementations validate strength and throw {@code BaobabValidationException} with a reason
 * the user can act on; a wrong current password is a {@code BaobabPermissionDeniedException}.</p>
 */
public interface BaobabCredentialManager {

    /** The signed-in user replaces their own password, proving it is them with the current one. */
    void changePassword(String tenantId, String username, String currentPassword, String newPassword);

    /** An administrator sets a user's password: a new account, or a reset. */
    void setPassword(String tenantId, String username, String newPassword);
}
