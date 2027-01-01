package com.baobab.server.home;

import com.baobab.core.document.AppHome;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.generator.BaobabSourceWrites;
import com.baobab.core.home.BaobabAppHomes;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.AppsTurnedOff;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants.Resources;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import com.baobab.server.runtime.BaobabRuntimeModeGuard;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/** Keeps the copies of each app's home. The app's own version stays in its files. */
@Service
public class AppHomes extends DocumentService<AppHome> implements BaobabAppHomes {
    private final BaobabSecurityService security;
    private final WorkspaceAppResourceLoader apps;
    private final BaobabRuntimeModeGuard mode;
    private final HomeData data;
    private final ObjectProvider<BaobabSourceWrites> sourceWrites;

    public AppHomes(BaobabDB db, BResourceRegistry registry, BaobabSecurityService security, WorkspaceAppResourceLoader apps,
            BaobabRuntimeModeGuard mode, HomeData data, ObjectProvider<BaobabSourceWrites> sourceWrites) {
        super(db, registry, AppHome.class);
        this.security = security;
        this.apps = apps;
        this.mode = mode;
        this.data = data;
        this.sourceWrites = sourceWrites;
    }

    @Override
    @Transactional(readOnly = true)
    public Home home(String appId) {
        requireOpen(appId);
        Copies copies = copies(appId);
        Level level = copies.mine().isPresent() ? Level.USER : copies.site().isPresent() ? Level.SITE : copies.shipped() != null ? Level.APP : null;
        Map<String, Object> shown = level == null ? null : switch (level) {
            case USER -> page(copies.mine().get());
            case SITE -> page(copies.site().get());
            case APP -> copies.shipped();
        };
        Map<String, Object> below = copies.below(level);
        boolean outdated = below != null && !fingerprint(below).equals(
                (level == Level.USER ? copies.mine() : copies.site()).map(AppHome::getBasedOn).orElse(null));
        return new Home(appId, level, shown, outdated, canDesign(appId), canDesign(appId) && sourceFile(appId).isPresent());
    }

    @Override
    @Transactional
    public Home save(String appId, Level level, Map<String, Object> input) {
        requireOpen(appId);
        Map<String, Object> page = HomePageRules.clean(input);
        Copies copies = copies(appId);
        if (!canDesign(appId)) {
            if (level != Level.USER) {
                throw new BaobabPermissionDeniedException("Changing this home for everyone needs design rights on the app.");
            }
            HomePageRules.requireNoNewCode(page, Stream.of(copies.shipped(), copies.site().map(this::page).orElse(null),
                    copies.mine().map(this::page).orElse(null)).filter(Objects::nonNull).toList());
        }
        if (level == Level.APP) {
            writeSource(appId, page);
            copies.site().ifPresent(this::delete);
        } else {
            AppHome copy = (level == Level.USER ? copies.mine() : copies.site()).orElseGet(() -> newCopy(appId, level));
            copy.setPage(BaobabJsonUtils.toJson(page));
            Map<String, Object> below = copies.below(level);
            copy.setBasedOn(below == null ? null : fingerprint(below));
            save(copy);
        }
        // What was just given to everyone replaces the person's own copy, or they would not see it.
        if (level != Level.USER) {
            copies.mine().ifPresent(this::delete);
        }
        return home(appId);
    }

    @Override
    @Transactional
    public Home reset(String appId, Level level) {
        requireOpen(appId);
        if (level == Level.APP) {
            throw new BaobabValidationException("The app's own home is part of its files.");
        }
        if (level == Level.SITE && !canDesign(appId)) {
            throw new BaobabPermissionDeniedException("Changing this home for everyone needs design rights on the app.");
        }
        Copies copies = copies(appId);
        (level == Level.USER ? copies.mine() : copies.site()).ifPresent(this::delete);
        return home(appId);
    }

    @Override
    public Map<String, Map<String, Object>> data(List<Map<String, Object>> blocks) {
        return data.answer(blocks);
    }

    private record Copies(@Nullable Map<String, Object> shipped, Optional<AppHome> site, Optional<AppHome> mine) {
        /** The home a copy at this level was made from. */
        private @Nullable Map<String, Object> below(@Nullable Level level) {
            if (level == null || level == Level.APP) {
                return null;
            }
            return level == Level.USER && site.isPresent() ? BaobabJsonUtils.toMap(site.get().getPage()) : shipped;
        }
    }

    private Copies copies(String appId) {
        return new Copies(shipped(appId), getDocument(Resources.APP_HOME, name(appId, Level.SITE)),
                getDocument(Resources.APP_HOME, name(appId, Level.USER)));
    }

    private @Nullable Map<String, Object> shipped(String appId) {
        return (builtIn(appId) ? builtInHome(appId) : apps.loadAppHome(appId).map(Object::toString)).map(json -> HomePageRules.clean(BaobabJsonUtils.toMap(json))).orElse(null);
    }

    /** Homes Baobab ships itself rather than an app: Desk's first page and the Workflows, Users, Notifications, Jobs, Logs and Build homes. */
    private static boolean builtIn(String appId) {
        return Set.of(DESK, WORKFLOWS, USERS, NOTIFICATIONS, JOBS, BOTS, LOGS, BUILD).contains(appId);
    }

    private static Optional<String> builtInHome(String appId) {
        try (var file = AppHomes.class.getResourceAsStream("/baobab/" + appId + ".page.json")) {
            return file == null ? Optional.empty() : Optional.of(new String(file.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException failure) {
            throw new BaobabConfigurationException("Could not read the " + appId + " home", failure);
        }
    }

    private Map<String, Object> page(AppHome copy) {
        return BaobabJsonUtils.toMap(copy.getPage());
    }

    private AppHome newCopy(String appId, Level level) {
        AppHome copy = new AppHome();
        copy.setResourceType(Resources.APP_HOME);
        copy.setName(name(appId, level));
        copy.setAppId(appId);
        copy.setForUser(level == Level.USER ? user() : null);
        return copy;
    }

    /** One copy for each app and person: the name makes a second one impossible. */
    private static String name(String appId, Level level) {
        String key = level == Level.USER ? appId + ":" + user() : appId;
        return UUID.nameUUIDFromBytes(("home:" + key).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String user() {
        return TenantContext.requireCurrent().userId();
    }

    private static String fingerprint(Map<String, Object> page) {
        return UUID.nameUUIDFromBytes(BaobabJsonUtils.toJson(page).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private void requireOpen(String appId) {
        // Everyone who signs in sees the built-in homes; each block still shows only what they may read.
        if (!builtIn(appId) && !security.hasModuleAccess(appId)) {
            throw new BaobabPermissionDeniedException(AppsTurnedOff.app(appId)
                    ? AppsTurnedOff.refusal(appId) : "Not permitted to open " + appId);
        }
    }

    private boolean canDesign(String appId) {
        // Desk's page runs in everyone's browser, so rights on one app are not enough.
        return builtIn(appId) ? security.canDesign(Resources.APP_HOME) : security.currentSnapshot().canDesignModule(appId);
    }

    private Optional<Path> sourceFile(String appId) {
        return mode.mode().allowsAuthoringMutation() ? apps.appHomeSource(appId) : Optional.empty();
    }

    private void writeSource(String appId, Map<String, Object> page) {
        mode.requireAuthoringMutationAllowed();
        Path file = sourceFile(appId).orElseThrow(() ->
                new BaobabValidationException("This app is installed as a package, so its files cannot be changed here."));
        try {
            Files.writeString(file, BaobabJsonUtils.toPrettyJson(page) + "\n");
            sourceWrites.ifAvailable(writes -> writes.record(file));
        } catch (IOException failure) {
            throw new BaobabConfigurationException("Could not write " + file.getFileName(), failure);
        }
    }
}
