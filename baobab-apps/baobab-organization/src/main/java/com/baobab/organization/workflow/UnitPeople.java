package com.baobab.organization.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.organization.directory.OrganizationDirectory;
import com.baobab.organization.directory.OrganizationSettingsCache;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What workflow approvers and scopes need: a record's unit, its manager or head, a person's units and the units
 * above a unit. A person's units and a unit's line are kept for a minute per workspace (workflow scopes ask for every record on a
 * queue page), and dropped on this server when an Assignment or Organization Unit is saved.
 */
@Component
public class UnitPeople {
    private static final long KEEP_MILLIS = 60_000;
    private static final int MAX_KEPT = 20_000;

    private final OrganizationDirectory directory;
    private final OrganizationSettingsCache settings;
    private final Map<String, Kept> units = new ConcurrentHashMap<>();

    private final Map<String, KeptLine> lines = new ConcurrentHashMap<>();

    private record Kept(long at, Set<UUID> own) {
    }

    private record KeptLine(long at, List<UUID> line) {
    }

    public UnitPeople(OrganizationDirectory directory, OrganizationSettingsCache settings) {
        this.directory = directory;
        this.settings = settings;
    }

    /** The record's unit, from the field Organization Settings names for its type or its only Link to a unit. */
    public Optional<UUID> unitOf(BaobabDocument record) {
        if (record == null) return Optional.empty();
        return settings.unitField(record.getResourceType())
                .flatMap(field -> BaobabUuidUtils.parseUuid(record.fieldValue(field.field())));
    }

    /** The holder of {@code duty} for the record's unit, or the nearest unit above it with one. */
    public List<String> holderFor(BaobabDocument record, Optional<UUID> duty, String label) {
        Optional<UUID> unit = unitOf(record);
        if (unit.isEmpty() || duty.isEmpty()) return List.of();
        return directory.nearestHolder(unit.get(), duty.get(), null, label).map(found -> List.of(found.email())).orElse(List.of());
    }

    /** The person's current units. */
    public Set<UUID> unitsOf(String email) {
        String key = com.baobab.core.Baobab.tenant() + "|" + (email == null ? "" : email.trim().toLowerCase(java.util.Locale.ROOT));
        Kept kept = units.get(key);
        if (kept == null || System.currentTimeMillis() - kept.at() > KEEP_MILLIS) {
            if (units.size() > MAX_KEPT) units.clear();
            kept = new Kept(System.currentTimeMillis(), Set.copyOf(directory.unitsOf(email)));
            units.put(key, kept);
        }
        return kept.own();
    }

    /** The unit and every unit above it, nearest first. */
    public List<UUID> lineOf(UUID unit) {
        String key = com.baobab.core.Baobab.tenant() + "|" + unit;
        KeptLine kept = lines.get(key);
        if (kept == null || System.currentTimeMillis() - kept.at() > KEEP_MILLIS) {
            if (lines.size() > MAX_KEPT) lines.clear();
            kept = new KeptLine(System.currentTimeMillis(), List.copyOf(directory.lineUp(unit)));
            lines.put(key, kept);
        }
        return kept.line();
    }

    public void forget() {
        units.clear();
        lines.clear();
    }

    @BaobabHook(resource = "Assignment", event = HookEvent.AFTER_SAVE)
    public void assignmentSaved(BaobabDocument ignored) {
        forget();
    }

    @BaobabHook(resource = "OrganizationUnit", event = HookEvent.AFTER_SAVE)
    public void unitSaved(BaobabDocument ignored) {
        forget();
    }
}
