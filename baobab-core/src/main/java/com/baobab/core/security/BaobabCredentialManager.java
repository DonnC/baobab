package com.baobab.core.security;

import com.baobab.core.exception.BaobabValidationException;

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

    /**
     * Makes the user choose a new password at their next sign-in; until then their session may only change it.
     * Managers that cannot do this keep the default, which refuses.
     */
    default void requirePasswordChange(String tenantId, String username) {
        throw new BaobabValidationException("This deployment cannot ask users for a new password at sign-in");
    }
}
