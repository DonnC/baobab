package com.baobab.server.portal;

import com.baobab.core.utils.BaobabConstants;
import tools.jackson.core.JacksonException;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import com.baobab.server.config.BaobabWorkspaceLocator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Startup snapshot of trusted, installed app frontend bundles. Never a business-data grant. */
@Component
public class PortalRegistry implements RequestMatcher {
    public static final String MANIFEST = "baobab/portals.json";
    public static final String DESK_PREFIX = "/desk-ui";
    private static final Set<String> RESERVED = BaobabConstants.RESERVED_ADDRESSES;
    private final List<Portal> portals;

    public PortalRegistry(WorkspaceAppResourceLoader loader, ObjectMapper mapper) {
        this(loader, mapper, null);
    }

    public PortalRegistry(WorkspaceAppResourceLoader loader, ObjectMapper mapper, BaobabWorkspaceLocator locator) {
        this(loader, mapper, locator, null);
    }

    /**
     * {@code deskPath} serves a built Desk: a folder of the workspace, as {@code baobab up} does in a clone, or an
     * absolute folder, as it does in a project whose Desk comes with its pinned runtime. A packaged runtime serves its
     * own {@code runtime/desk}. A relative path may not leave the workspace; an absolute one is the operator's choice.
     */
    @Autowired
    public PortalRegistry(WorkspaceAppResourceLoader loader, ObjectMapper mapper, BaobabWorkspaceLocator locator,
                          @Value("${baobab.runtime.desk-path:}") String deskPath) {
        List<Portal> discovered = new ArrayList<>();
        if (locator != null) {
            Path workspace = locator.workspaceRoot();
            boolean packaged = Files.isRegularFile(workspace.resolve(".baobab/production-runtime.json"));
            Path desk = deskPath != null && !deskPath.isBlank() ? workspace.resolve(deskPath).normalize()
                    : workspace.resolve("runtime/desk");
            if ((packaged || deskPath != null && !deskPath.isBlank()) && Files.isRegularFile(desk.resolve("index.html"))) {
                try {
                    Path realRoot = desk.toRealPath();
                    boolean chosen = deskPath != null && Path.of(deskPath).isAbsolute();
                    if (!chosen && !realRoot.startsWith(workspace.toRealPath())) {
                        throw new BaobabConfigurationException("Desk bundle escapes runtime directory");
                    }
                    try (var paths = Files.walk(desk)) {
                        if (paths.anyMatch(Files::isSymbolicLink)) {
                            throw new BaobabConfigurationException("Desk bundles must not contain symbolic links");
                        }
                    }
                    discovered.add(new Portal("framework-desk", DESK_PREFIX, realRoot, null));
                } catch (IOException | JacksonException exception) {
                    throw new BaobabConfigurationException("Cannot load compiled Desk", exception);
                }
            }
        }
        for (var module : loader.installedAppModules()) {
            Path source = module.moduleDir().resolve("src/main/resources");
            Path resources = Files.isRegularFile(source.resolve(MANIFEST)) ? source : module.moduleDir();
            Path manifest = resources.resolve(MANIFEST);
            if (!Files.isRegularFile(manifest)) continue;
            try {
                var definition = mapper.readTree(manifest.toFile());
                if (definition.path("version").asInt(0) != 1 || !definition.path("portals").isArray()) {
                    throw new BaobabConfigurationException("Unsupported portal manifest: " + manifest);
                }
                for (var item : definition.path("portals")) {
                    String id = item.path("id").asString("");
                    String prefix = item.path("prefix").asString("");
                    if (!id.matches("[a-z][a-z0-9-]*") || !validPrefix(prefix)) {
                        throw new BaobabConfigurationException("Invalid portal id or prefix in " + manifest);
                    }
                    if (discovered.stream().anyMatch(existing -> overlaps(existing.prefix(), prefix))) {
                        throw new BaobabConfigurationException("Overlapping portal prefix: " + prefix);
                    }
                    Path root = resources.resolve("baobab/portals").resolve(id);
                    if (!Files.isRegularFile(root.resolve("index.html"))) {
                        throw new BaobabConfigurationException("Portal " + id + " is not built; run baobab portal build before server startup");
                    }
                    Path realRoot = root.toRealPath();
                    if (!realRoot.startsWith(resources.toRealPath())) {
                        throw new BaobabConfigurationException("Portal bundle escapes its app resources: " + id);
                    }
                    // Reject links rather than letting an asset alias disclose unrelated workspace files.
                    try (var paths = Files.walk(root)) {
                        if (paths.anyMatch(Files::isSymbolicLink)) {
                            throw new BaobabConfigurationException("Portal bundles must not contain symbolic links: " + id);
                        }
                    }
                    discovered.add(new Portal(id, prefix, realRoot, module.manifest() == null ? null : module.manifest().appId()));
                }
            } catch (IOException | JacksonException exception) {
                throw new BaobabConfigurationException("Cannot load portal manifest: " + manifest, exception);
            }
        }
        portals = List.copyOf(discovered);
    }

    public List<Portal> portals() { return portals; }

    public static boolean validPrefix(String prefix) {
        return prefix != null && prefix.matches("/[a-z][a-z0-9-]*(/[a-z][a-z0-9-]*)*")
                && !RESERVED.contains(prefix.substring(1).split("/")[0]);
    }

    private static boolean overlaps(String left, String right) {
        return left.equals(right) || left.startsWith(right + "/") || right.startsWith(left + "/");
    }

    @Override public boolean matches(HttpServletRequest request) {
        if (!Set.of("GET", "HEAD").contains(request.getMethod())) return false;
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return portals.stream().anyMatch(portal -> path.equals(portal.prefix()) || path.startsWith(portal.prefix() + "/"));
    }

    /** A hosted bundle; {@code appId} is the app that ships it, or null for Desk itself. */
    public record Portal(String id, String prefix, Path root, String appId) { }
}
