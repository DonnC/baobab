package com.baobab.organization.workflow;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.siteevent.BaobabOnSiteEvent;
import com.baobab.core.siteevent.SiteEvent;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.organization.directory.OrganizationChanges;
import com.baobab.organization.directory.OrganizationDirectory;
import com.baobab.organization.directory.OrganizationSettingsCache;
import java.util.Locale;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * What workflow approvers and scopes need: a record's unit, its manager or head, a person's units and the units
 * above a unit. A person's units and a unit's line are kept for a minute per workspace (workflow scopes ask for every record on a
 * queue page), and dropped on this server when an Assignment or Organization Unit is saved or deleted, again after
 * commit. Other servers see a change within a minute.
 */
@Component
public class UnitPeople {
    private static final long KEEP_MILLIS = 60_000;
    private static final int MAX_KEPT = 20_000;

    private final OrganizationDirectory directory;
    private final OrganizationSettingsCache settings;
    private final Map<String, Kept> units = new ConcurrentHashMap<>();

    private final Map<String, KeptLine> lines = new ConcurrentHashMap<>();

    private final Map<String, KeptCover> covers = new ConcurrentHashMap<>();

    private record Kept(long at, Set<UUID> own) {
    }

    private record KeptCover(long at, Optional<List<UUID>> units) {
    }

    /** Most units {@link #coveredUnits} lists; a person covering more is limited with a tree subquery instead. */
    public static final int MAX_COVERED = 2_000;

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

    /** Whoever leads the record's unit (any responsibility that leads a unit), or the nearest unit above with one. */
    public List<String> leaderFor(BaobabDocument record) {
        Optional<UUID> unit = unitOf(record);
        if (unit.isEmpty() || settings.leadIds().isEmpty()) return List.of();
        return directory.nearestHolder(unit.get(), settings.leadIds(), null, "Manager").map(found -> List.of(found.email())).orElse(List.of());
    }

    /** The holder of {@code duty} for the record's unit, or the nearest unit above it with one. */
    public List<String> holderFor(BaobabDocument record, Optional<UUID> duty, String label) {
        Optional<UUID> unit = unitOf(record);
        if (unit.isEmpty() || duty.isEmpty()) return List.of();
        return directory.nearestHolder(unit.get(), duty.get(), null, label).map(found -> List.of(found.email())).orElse(List.of());
    }

    /** The person's current units. */
    public Set<UUID> unitsOf(String email) {
        String key = Baobab.tenant() + "|" + (email == null ? "" : email.trim().toLowerCase(Locale.ROOT));
        Kept kept = units.get(key);
        if (kept == null || System.currentTimeMillis() - kept.at() > KEEP_MILLIS) {
            if (units.size() > MAX_KEPT) units.clear();
            kept = new Kept(System.currentTimeMillis(), Set.copyOf(directory.unitsOf(email)));
            units.put(key, kept);
        }
        return kept.own();
    }

    /**
     * The person's units and every unit below them, at most {@value #MAX_COVERED}; empty when they cover more. One
     * read on the unit tree's path index, kept with their units.
     */
    public Optional<List<UUID>> coveredUnits(String email) {
        String key = Baobab.tenant() + "|" + (email == null ? "" : email.trim().toLowerCase(Locale.ROOT));
        KeptCover kept = covers.get(key);
        if (kept == null || System.currentTimeMillis() - kept.at() > KEEP_MILLIS) {
            if (covers.size() > MAX_KEPT) covers.clear();
            Set<UUID> own = unitsOf(email);
            Optional<List<UUID>> units;
            if (own.isEmpty()) {
                units = Optional.of(List.of());
            } else {
                List<List<FilterCriterion>> groups = own.stream()
                        .map(unit -> List.of(new FilterCriterion("name",
                                SqlFilterOperator.DESCENDANT_OF_OR_SELF, unit.toString()))).toList();
                @SuppressWarnings("unchecked")
                List<FilterCriterion>[] array = groups.toArray(new List[0]);
                List<FilterCriterion> filters = List.of(FilterCriterion.anyOf(array));
                List<UUID> found = Baobab.asSystem(() -> Baobab.db().getList(
                                Baobab.meta().getRequired(OrganizationDirectory.UNIT), filters, MAX_COVERED + 1, 0))
                        .stream().map(unit -> BaobabUuidUtils.toUuid(unit.getId())).toList();
                units = found.size() > MAX_COVERED ? Optional.empty() : Optional.of(found);
            }
            kept = new KeptCover(System.currentTimeMillis(), units);
            covers.put(key, kept);
        }
        return kept.units();
    }

    /** The unit and every unit above it, nearest first. */
    public List<UUID> lineOf(UUID unit) {
        String key = Baobab.tenant() + "|" + unit;
        KeptLine kept = lines.get(key);
        if (kept == null || System.currentTimeMillis() - kept.at() > KEEP_MILLIS) {
            if (lines.size() > MAX_KEPT) lines.clear();
            kept = new KeptLine(System.currentTimeMillis(), List.copyOf(directory.lineUp(unit)));
            lines.put(key, kept);
        }
        return kept.line();
    }

    /** Sent to every server when units or assignments change. */
    public static final String TOPIC = "organization.people-changed";

    public void forget() {
        units.clear();
        lines.clear();
        covers.clear();
    }

    @BaobabOnSiteEvent(TOPIC)
    void changedElsewhere(SiteEvent event) {
        forget();   // also when sent from here: a folded message can stand for another server's change
    }

    /**
     * Dropped now and again when the transaction ends, committed or rolled back, so nothing read in between (which may
     * include the transaction's own uncommitted changes) is kept.
     */
    private void forgetAfterCommit() {
        forget();
        OrganizationChanges.tell(TOPIC);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCompletion(int status) {
                            forget();
                        }
                    });
        }
    }

    @BaobabHook(resource = "Assignment", event = HookEvent.AFTER_SAVE)
    public void assignmentSaved(BaobabDocument ignored) {
        forgetAfterCommit();
    }

    @BaobabHook(resource = "Assignment", event = HookEvent.AFTER_DELETE)
    public void assignmentDeleted(BaobabDocument ignored) {
        forgetAfterCommit();
    }

    @BaobabHook(resource = "OrganizationUnit", event = HookEvent.AFTER_SAVE)
    public void unitSaved(BaobabDocument ignored) {
        forgetAfterCommit();
    }

    @BaobabHook(resource = "OrganizationUnit", event = HookEvent.AFTER_DELETE)
    public void unitDeleted(BaobabDocument ignored) {
        forgetAfterCommit();
    }
}
