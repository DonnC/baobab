package com.baobab.server.settings;

import com.baobab.server.auth.LoginRateLimiter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Connects System Settings to parts built before them: the sign-in limiter's wrong-password limit. */
@Component
class SettingsWiring {

    SettingsWiring(WorkspaceSettings settings, ObjectProvider<LoginRateLimiter> limiter) {
        limiter.ifAvailable(found -> found.limitAccountsBy(tenant -> settings.of(tenant).security().signInAttempts()));
    }
}
