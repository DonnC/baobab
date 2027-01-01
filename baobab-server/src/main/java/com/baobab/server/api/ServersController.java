package com.baobab.server.api;

import com.baobab.core.servers.BaobabServer;
import com.baobab.server.shared.ServerRoster;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The servers running this site, what is wrong between them, and how the shared caches are used; System Managers of
 * the main workspace only.
 */
@RestController
@RequestMapping("/api/system")
public class ServersController {
    private final ServerRoster servers;
    private final com.baobab.core.redis.BaobabRedisApps redis;

    public ServersController(ServerRoster servers, com.baobab.core.redis.BaobabRedisApps redis) {
        this.servers = servers;
        this.redis = redis;
    }

    /**
     * The names, types and time left of one app's own Redis keys in a workspace (default: the main one), at most 500.
     * Never their values. Main-workspace System Manager; needs Redis.
     */
    @GetMapping("/redis/{app}/keys")
    public ResponseEntity<List<com.baobab.core.redis.BaobabRedis.KeyInfo>> appKeys(
            @org.springframework.web.bind.annotation.PathVariable String app,
            @org.springframework.web.bind.annotation.RequestParam(required = false) String workspace,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "200") int limit) {
        servers.requireOperator();
        var keys = redis.app(app).inWorkspace(workspace == null || workspace.isBlank()
                ? com.baobab.core.utils.BaobabConstants.DEFAULT_TENANT : workspace);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(keys.keys(Math.min(Math.max(limit, 1), 500)));
    }

    /** {@code sharedStore} is false without Redis: each server then sees only itself. */
    public record Servers(List<BaobabServer> servers, List<String> problems, boolean sharedStore) { }

    @GetMapping("/servers")
    public ResponseEntity<Servers> list() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Servers(servers.list(), servers.problems(), servers.sharedStore()));
    }

    /** Each shared cache's hits and misses across the running servers, busiest first. */
    @GetMapping("/caches")
    public ResponseEntity<List<com.baobab.core.cache.CacheUse>> caches() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(servers.caches());
    }

    /** Drops one cache's entries everywhere; they are worked out again when next asked for. */
    @org.springframework.web.bind.annotation.PostMapping("/caches/{name}/clear")
    public java.util.Map<String, Long> clear(@org.springframework.web.bind.annotation.PathVariable String name) {
        return java.util.Map.of("dropped", servers.clearCache(name));
    }
}
