package com.baobab.server.api;

import com.baobab.core.security.BaobabKeyRotation;
import com.baobab.core.security.BaobabConfirmations;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * The site key: which keys the site holds, rotating to a new one and retiring old ones. System Managers of the main
 * workspace only; changing anything asks the person to confirm it is them first ({@code Baobab.requireConfirmed()}). Key ids only, never key material.
 */
@RestController
@RequestMapping("/api/system/secret-keys")
public class SiteKeyController {
    private final BaobabKeyRotation rotation;
    private final BaobabConfirmations confirmation;

    public SiteKeyController(BaobabKeyRotation rotation, BaobabConfirmations confirmation) {
        this.rotation = rotation;
        this.confirmation = confirmation;
    }

    @GetMapping
    public ResponseEntity<BaobabKeyRotation.Status> status() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rotation.status());
    }

    @PostMapping("/rotate")
    public ResponseEntity<Map<String, Object>> rotate(@RequestBody(required = false) Map<String, String> input, Authentication authentication) {
        confirmation.require();
        return ResponseEntity.accepted().body(Map.of("job", rotation.rotate()));
    }

    @PostMapping("/retire")
    public ResponseEntity<Map<String, Object>> retire(@RequestBody(required = false) Map<String, String> input, Authentication authentication) {
        confirmation.require();
        return ResponseEntity.ok(Map.of("retired", rotation.retire()));
    }
}
