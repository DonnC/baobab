package com.baobab.server.sharing;

import com.baobab.core.security.BaobabRecordSharing;
import com.baobab.core.security.RecordGrant;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Sharing one record with a user or role. Every call is checked against the record by {@link RecordSharing}. */
@RestController
@RequestMapping("/api/shares")
@PreAuthorize("isAuthenticated()")
public class RecordSharingController {
    private final RecordSharing sharing;

    public RecordSharingController(RecordSharing sharing) {
        this.sharing = sharing;
    }

    /** Records shared with the caller. */
    @GetMapping
    public List<BaobabRecordSharing.SharedRecord> sharedWithMe(@RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "0") int offset) {
        return sharing.sharedWithMe(limit, offset);
    }

    /** What the caller may do with one record. */
    @GetMapping("/{type}/{name}/access")
    public RecordSharing.Access access(@PathVariable String type, @PathVariable String name) {
        return sharing.access(type, name);
    }

    @GetMapping("/{type}/{name}")
    public List<RecordSharing.ShareView> shares(@PathVariable String type, @PathVariable String name) {
        return sharing.shares(type, name);
    }

    @GetMapping("/{type}/{name}/recipients")
    public List<BaobabRecordSharing.RecipientOption> recipients(@PathVariable String type, @PathVariable String name,
            @RequestParam(name = "q", required = false) String query, @RequestParam(defaultValue = "20") int limit) {
        return sharing.recipients(type, name, query, limit);
    }

    @PostMapping("/{type}/{name}")
    public RecordSharing.ShareView share(@PathVariable String type, @PathVariable String name, @RequestBody RecordGrant grant) {
        return sharing.share(type, name, grant);
    }

    @DeleteMapping("/{type}/{name}/{share}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable String type, @PathVariable String name, @PathVariable String share) {
        sharing.revoke(type, name, share);
    }
}
