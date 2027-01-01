package com.baobab.core.home;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * The home page of an app. The app ships one as {@code baobab/home.page.json}; a workspace and each person can keep a
 * changed copy. The nearest copy is shown: the person's, then the workspace's, then the app's.
 *
 * <p>Everything here acts as the current user. HTML, scripts and conditions need design rights on the app.</p>
 */
public interface BaobabAppHomes {

    /** Desk's own first page, kept and changed like an app's. Changing it for everyone needs design rights on App Home. */
    String DESK = "desk";
    /** The Workflows home under Settings: workflows, approvals and delegations. */
    String WORKFLOWS = "workflows";
    /** The Users home under Access: people, roles, permissions, connected apps and sign-in settings. */
    String USERS = "users";
    /** The Notifications home under Settings: channels, templates, rules, the email layout, and what was sent. */
    String NOTIFICATIONS = "notifications";
    /** The Jobs home under Operations: background jobs, scheduled jobs and app events. */
    String JOBS = "jobs";
    /** The Bots home: bots, their runs, and runs that need someone. */
    String BOTS = "bots";
    /** The Logs home under Operations: exceptions, record versions and metrics. */
    String LOGS = "logs";
    /** The Build home: document types, apps, workflows, client scripts, web pages and files. */
    String BUILD = "build";

    /** Whose home it is. */
    enum Level { APP, SITE, USER }

    /** The home the current user sees. Its page is null when the app has none. */
    Home home(String appId);

    /**
     * Keeps {@code page} for the current user ({@code USER}), for everyone in the workspace ({@code SITE}, design
     * rights) or in the app's own source files ({@code APP}, design rights in builder mode).
     */
    Home save(String appId, Level level, Map<String, Object> page);

    /** Drops the copy at this level, so the one below it shows again. */
    Home reset(String appId, Level level);

    /**
     * What Number and List blocks show, by fieldname: {@code {value}} or {@code {error}}. Only records and fields the
     * current user may read count. Blocks that name no document are left out, for a script to fill.
     */
    Map<String, Map<String, Object>> data(List<Map<String, Object>> blocks);

    /**
     * @param level    whose copy this is, or null when there is no home
     * @param outdated whether the home this copy was made from has changed since; saving the copy again settles it
     * @param canDesign whether the current user may change it for everyone and write HTML, scripts and conditions
     * @param canShip  whether the current user may save it to the app's own files here
     */
    record Home(@JsonProperty("app_id") String appId, @Nullable Level level, @Nullable Map<String, Object> page, boolean outdated,
                @JsonProperty("can_design") boolean canDesign, @JsonProperty("can_ship") boolean canShip) {}
}
