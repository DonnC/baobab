package com.baobab.server.api;

import com.baobab.core.module.BaobabApps;
import com.baobab.server.auth.PasswordConfirmation;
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
 * change asks for the person's password again. See {@link BaobabApps}.
 */
@RestController
@RequestMapping("/api/system/apps")
public class InstalledAppController {
    private final BaobabApps apps;
    private final PasswordConfirmation confirmation;

    public InstalledAppController(BaobabApps apps, PasswordConfirmation confirmation) {
        this.apps = apps;
        this.confirmation = confirmation;
    }

    @PostMapping("/{appId}/disable")
    public ResponseEntity<BaobabApps.Change> disable(@PathVariable String appId, @RequestBody(required = false) Map<String, String> input,
                                                     Authentication authentication) {
        confirmation.confirm(authentication, input == null ? null : input.get("password"));
        return ResponseEntity.ok(apps.disable(appId));
    }

    @PostMapping("/{appId}/enable")
    public ResponseEntity<BaobabApps.Change> enable(@PathVariable String appId, @RequestBody(required = false) Map<String, String> input,
                                                    Authentication authentication) {
        confirmation.confirm(authentication, input == null ? null : input.get("password"));
        return ResponseEntity.ok(apps.enable(appId));
    }
}
