package com.baobab.server.api;

import com.baobab.server.auth.IdentityConfirmation;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Confirming who you are before a sensitive change. Called by Baobab's confirmation page, which runs no form scripts.
 * {@code until} is null when the session has no current confirmation.
 */
@RestController
@RequestMapping("/api/auth/confirm")
public class IdentityConfirmationController {
    private final IdentityConfirmation confirmation;

    public IdentityConfirmationController(IdentityConfirmation confirmation) {
        this.confirmation = confirmation;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> status() {
        return answer(confirmation.until().orElse(null));
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> confirm(@RequestBody(required = false) Map<String, String> input) {
        return answer(confirmation.confirm(input == null ? null : input.get("password")));
    }

    private static ResponseEntity<Map<String, Object>> answer(Instant until) {
        Map<String, Object> body = new HashMap<>();
        body.put("until", until == null ? null : until.toString());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
