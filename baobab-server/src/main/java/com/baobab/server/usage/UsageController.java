package com.baobab.server.usage;

import com.baobab.core.limit.BaobabRateLimit;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.shared.Ranked;
import com.baobab.core.usage.BaobabUsage;
import java.util.List;
import java.util.Set;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** How Desk is used: the workspace's view for System Managers, each person's own, and Desk saying what it opened. */
@RestController
@RequestMapping("/api/usage")
public class UsageController {
    private final BaobabUsage usage;
    private final BResourceRegistry registry;
    private final BaobabSecurityService security;

    public UsageController(BaobabUsage usage, BResourceRegistry registry, BaobabSecurityService security) {
        this.usage = usage;
        this.registry = registry;
        this.security = security;
    }

    /** A document type and how often it was opened, with the label people see. */
    public record Opened(String documentType, String label, long count) { }

    public record Workspace(BaobabUsage.SignIns signIns, List<Opened> mostOpened) { }

    /** People signed in and the most opened document types; System Managers of the workspace. */
    @GetMapping
    public ResponseEntity<Workspace> workspace() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Workspace(usage.signIns(), labelled(usage.mostOpened(10), null)));
    }

    /** The signed-in person's most opened document types that they can still open, for Desk's search and shortcuts. */
    @GetMapping("/mine")
    public ResponseEntity<List<Opened>> mine() {
        Set<String> visible = Set.copyOf(security.visibleDocuments());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(labelled(usage.myMostOpened(12), visible));
    }

    /** Desk opened a list or record of this type. */
    @PostMapping("/opened/{documentType}")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    @BaobabRateLimit(max = 120)
    public ResponseEntity<Void> opened(@PathVariable String documentType) {
        usage.opened(documentType);
        return ResponseEntity.noContent().build();
    }

    private List<Opened> labelled(List<Ranked> ranked, Set<String> visible) {
        return ranked.stream()
                .filter(entry -> visible == null || visible.contains(entry.member()))
                .flatMap(entry -> registry.find(entry.member()).stream()
                        .map(definition -> new Opened(entry.member(), definition.resourceLabel(), Math.round(entry.score()))))
                .toList();
    }

    /** How many people opened the record this week, for types with Track Views ({@code -1} for others). */
    @org.springframework.web.bind.annotation.GetMapping("/seen/{documentType}/{name}")
    public java.util.Map<String, Long> seen(@org.springframework.web.bind.annotation.PathVariable String documentType,
                                  @org.springframework.web.bind.annotation.PathVariable String name) {
        return java.util.Map.of("people", usage.seenThisWeek(documentType, name));
    }
}
