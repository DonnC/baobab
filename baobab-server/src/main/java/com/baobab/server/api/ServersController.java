package com.baobab.server.api;

import com.baobab.core.cache.CacheUse;
import com.baobab.core.redis.BaobabRedis;
import com.baobab.core.redis.BaobabRedisApps;
import com.baobab.core.servers.BaobabServer;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.shared.ServerRoster;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The servers running this site, what is wrong between them, and how the shared caches are used; System Managers of
 * the main workspace only.
 */
@RestController
@RequestMapping("/api/system")
public class ServersController {
    private final ServerRoster servers;
    private final BaobabRedisApps redis;

    public ServersController(ServerRoster servers, BaobabRedisApps redis) {
        this.servers = servers;
        this.redis = redis;
    }

    /**
     * The names, types and time left of one app's own Redis keys in a workspace (default: the main one), at most 500.
     * Never their values. Main-workspace System Manager; needs Redis.
     */
    @GetMapping("/redis/{app}/keys")
    public ResponseEntity<List<BaobabRedis.KeyInfo>> appKeys(
            @PathVariable String app,
            @RequestParam(required = false) String workspace,
            @RequestParam(defaultValue = "200") int limit) {
        servers.requireOperator();
        var keys = redis.app(app).inWorkspace(workspace == null || workspace.isBlank()
                ? BaobabConstants.DEFAULT_TENANT : workspace);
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
    public ResponseEntity<List<CacheUse>> caches() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(servers.caches());
    }

    /** Drops one cache's entries everywhere; they are worked out again when next asked for. */
    @PostMapping("/caches/{name}/clear")
    public Map<String, Long> clear(@PathVariable String name) {
        return Map.of("dropped", servers.clearCache(name));
    }
}
