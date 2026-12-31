package com.baobab.server.api;

import com.baobab.core.module.BaobabApps;
import com.baobab.core.security.BaobabConfirmations;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Turning an installed app off and on, from the next start. System Managers of the main workspace only, and each
 * change asks the person to confirm it is them first ({@code Baobab.requireConfirmed()}). See {@link BaobabApps}.
 */
@RestController
@RequestMapping("/api/system/apps")
public class InstalledAppController {
    private final BaobabApps apps;
    private final BaobabConfirmations confirmation;

    public InstalledAppController(BaobabApps apps, BaobabConfirmations confirmation) {
        this.apps = apps;
        this.confirmation = confirmation;
    }

    @PostMapping("/{appId}/disable")
    public ResponseEntity<BaobabApps.Change> disable(@PathVariable String appId, @RequestBody(required = false) Map<String, String> input,
                                                     Authentication authentication) {
        confirmation.require();
        return ResponseEntity.ok(apps.disable(appId));
    }

    @PostMapping("/{appId}/enable")
    public ResponseEntity<BaobabApps.Change> enable(@PathVariable String appId, @RequestBody(required = false) Map<String, String> input,
                                                    Authentication authentication) {
        confirmation.require();
        return ResponseEntity.ok(apps.enable(appId));
    }
}
