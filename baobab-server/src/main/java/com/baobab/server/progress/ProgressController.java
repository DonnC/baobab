package com.baobab.server.progress;

import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.progress.BaobabProgressTracker;
import com.baobab.core.progress.ProgressState;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Where a piece of work stands, for the person it belongs to (or a System Manager); see {@code Baobab.progress}. */
@RestController
@RequestMapping("/api/progress")
@RequiredArgsConstructor
class ProgressController {
    private final BaobabProgressTracker progress;

    @GetMapping("/{key}")
    ProgressState read(@PathVariable String key) {
        var caller = TenantContext.current().orElse(null);
        return progress.read(key)
                .filter(state -> caller != null && (caller.systemMode() || caller.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)
                        || state.owner() != null && state.owner().equals(caller.userId())))
                // Someone else's work reads as unknown, so its key tells nothing.
                .orElseThrow(() -> new BaobabNotFoundException("Progress", key));
    }
}
