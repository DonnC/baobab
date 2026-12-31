package com.baobab.server.presence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.presence.BaobabPresence;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.api.AuthorizedDocumentWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Who else has a record open. Only for people who may read the record: for anyone else it is missing, so the answer
 * names nobody they could not already see working on it.
 */
@RestController
@RequestMapping("/api/presence")
@RequiredArgsConstructor
class PresenceController {
    private final BaobabPresence presence;
    private final AuthorizedDocumentWriter writer;
    private final GenericDocumentService documents;

    record Heartbeat(Boolean editing) {}

    record Person(String user, String name, boolean editing, Instant since) {}

    record Others(List<Person> others, long heartbeat_seconds) {}

    /** I have the record open ({@code editing}: with unsaved changes); answers who else has. */
    @PutMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    Others here(@PathVariable String documentType, @PathVariable String name, @RequestBody(required = false) Heartbeat body) {
        String record = readable(documentType, name);
        List<BaobabPresence.Here> others = presence.here(documentType, record, body != null && Boolean.TRUE.equals(body.editing()));
        Map<String, String> names = displayNames(others);
        return new Others(others.stream().map(here -> new Person(here.user(), names.getOrDefault(here.user(), here.user()),
                here.editing(), here.since())).toList(), BaobabPresence.HEARTBEAT.toSeconds());
    }

    /** I closed the record. */
    @DeleteMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    ResponseEntity<Void> leave(@PathVariable String documentType, @PathVariable String name) {
        presence.leave(documentType, readable(documentType, name));
        return ResponseEntity.noContent().build();
    }

    private String readable(String documentType, String name) {
        return writer.find(documentType, name).map(BaobabDocument::getName)
                .orElseThrow(() -> new BaobabNotFoundException(documentType, name));
    }

    /** Everyone shown, in one read: their display name, or their email when there is none. */
    private Map<String, String> displayNames(List<BaobabPresence.Here> others) {
        Set<String> emails = new LinkedHashSet<>();
        others.forEach(here -> emails.add(here.user()));
        if (emails.isEmpty()) return Map.of();
        List<BaobabDocument> users = TenantContext.callAs(TenantContext.system(TenantContext.requireTenantId()),
                () -> documents.getList(BaobabConstants.Resources.USER,
                        List.of(new FilterCriterion("email", SqlFilterOperator.IN, List.copyOf(emails))), emails.size(), 0));
        Map<String, String> names = new HashMap<>();
        for (BaobabDocument user : users) {
            Object email = user.fieldValue("email");
            Object display = user.fieldValue("display_name");
            if (email != null && display != null && !display.toString().isBlank()) names.put(email.toString(), display.toString());
        }
        return names;
    }
}
