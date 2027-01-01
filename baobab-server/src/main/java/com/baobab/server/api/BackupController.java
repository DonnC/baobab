package com.baobab.server.api;

import com.baobab.core.backup.BaobabBackups;
import com.baobab.core.security.BaobabConfirmations;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * The site's backups: the settings that apply, the backups kept and the latest runs, and a backup now. System
 * Managers of the main workspace only; a backup now asks the person to confirm it is them first. Names and sizes
 * only: never a backup's content, the passphrase or a key.
 */
@RestController
@RequestMapping("/api/system/backups")
public class BackupController {
    private final BaobabBackups backups;
    private final BaobabConfirmations confirmation;

    public BackupController(BaobabBackups backups, BaobabConfirmations confirmation) {
        this.backups = backups;
        this.confirmation = confirmation;
    }

    @GetMapping
    public ResponseEntity<BaobabBackups.Status> status() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(backups.status());
    }

    @PostMapping("/run")
    public ResponseEntity<Map<String, Object>> run() {
        confirmation.require();
        return ResponseEntity.accepted().body(Map.of("job", backups.backUpNow()));
    }
}
