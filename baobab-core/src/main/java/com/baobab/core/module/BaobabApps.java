package com.baobab.core.module;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Turning an installed app off and on again, as a decision about using it, without uninstalling it. Nothing is deleted:
 * its records, files and settings stay in the database. The change takes effect when Baobab next starts, since an app's
 * code loads at start. While it is off, its document types, app home, menus, portals, jobs, schedules, hooks,
 * notification rules and workflows are not there; turning it on again brings them back as they were, and its scheduled
 * jobs run again from their next time, without catching up the runs missed.
 *
 * <p>Turning an app off is refused while an app that is on needs it; turning one on is refused until the apps it needs
 * are on. Each change is recorded as an Installed App Event with who made it.
 *
 * <pre>{@code
 * Baobab.apps().disable("loans");   // Change("loans", false, true, "Loans is turned off. Restart Baobab to finish.")
 * Baobab.apps().enable("loans");
 * }</pre>
 */
public interface BaobabApps {

    /** Turns the app off from the next start. */
    Change disable(String appId);

    /** Turns the app on again from the next start. */
    Change enable(String appId);

    /**
     * The result: whether the app will be on, whether anything changed (false when it already was as asked) and a
     * sentence to show.
     */
    record Change(@JsonProperty("app_id") String appId, @JsonProperty("enabled") boolean enabled,
                  @JsonProperty("changed") boolean changed, @JsonProperty("message") String message) {
    }
}
