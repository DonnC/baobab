package com.baobab.organization.directory;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.siteevent.BaobabOnSiteEvent;
import com.baobab.core.siteevent.SiteEvent;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.core.utils.CommittedEffects;
import com.baobab.organization.document.OrganizationRole;
import com.baobab.organization.document.OrganizationSettings;
import com.baobab.organization.document.OrganizationUnitField;
import com.baobab.organization.document.Responsibility;
import com.baobab.organization.service.ResponsibilityService;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Organization Settings and Responsibility names, read once per workspace and kept for a minute, or until either is
 * saved on this server. Workflow scopes and record scopes ask on every list, so they must not read the database each
 * time; another server sees a change within a minute.
 */
@Component
public class OrganizationSettingsCache {
    static final long KEEP_MILLIS = 60_000;
    private static final String MANAGER = "Manager";
    private static final String HEAD = "Head";

    private final ResponsibilityService responsibilities;
    private final Map<String, Snapshot> byTenant = new ConcurrentHashMap<>();

    public OrganizationSettingsCache(ResponsibilityService responsibilities) {
        this.responsibilities = responsibilities;
    }

    /** One document type's unit field and visibility rule. */
    public record UnitField(String documentType, String field, boolean recordsByUnit, boolean includeBelow) {
    }

    private record Snapshot(long readAt, UUID manager, List<UUID> leads, Set<UUID> oneHolder, UUID head, Map<String, UUID> dutyIds, Map<UUID, String> dutyNames,
                            Map<String, UnitField> unitFields, Set<String> everyUnitRoles) {
    }

    public Optional<UUID> managerId() {
        return Optional.ofNullable(snapshot().manager());
    }

    /** Every responsibility whose holder leads the unit: the Manager responsibility and each ticked "Leads the unit". */
    public List<UUID> leadIds() {
        return snapshot().leads();
    }

    /** Whether only one person holds this responsibility (by name) for a unit at a time. */
    public boolean oneHolder(String responsibility) {
        return responsibilityId(responsibility).map(snapshot().oneHolder()::contains).orElse(false);
    }

    public Optional<UUID> headId() {
        return Optional.ofNullable(snapshot().head());
    }

    public Optional<UUID> responsibilityId(String nameOrId) {
        Snapshot snapshot = snapshot();
        return BaobabUuidUtils.parseUuid(nameOrId).filter(snapshot.dutyNames()::containsKey)
                .or(() -> Optional.ofNullable(snapshot.dutyIds().get(nameOrId == null ? "" : nameOrId.trim().toLowerCase(Locale.ROOT))));
    }

    public Optional<String> responsibilityName(UUID id) {
        return Optional.ofNullable(snapshot().dutyNames().get(id));
    }

    /** Roles whose people see records of every unit. */
    public Set<String> everyUnitRoles() {
        return snapshot().everyUnitRoles();
    }

    /**
     * The field holding a record's unit: the one Organization Settings names for the type, else its only Link to
     * Organization Unit. Empty when it has none, or several and settings name none.
     */
    public Optional<UnitField> unitField(String documentType) {
        UnitField configured = snapshot().unitFields().get(documentType);
        if (configured != null) return Optional.of(configured);
        Optional<BResourceDefinition> definition = Baobab.meta().find(documentType);
        if (definition.isEmpty()) return Optional.empty();
        List<String> links = definition.get().fields().stream()
                .filter(field -> field.fieldtype() == BFieldType.LINK && OrganizationDirectory.UNIT.equals(field.options()))
                .map(BFieldDefinition::fieldname).toList();
        return links.size() == 1 ? Optional.of(new UnitField(documentType, links.get(0), false, false)) : Optional.empty();
    }

    /** Document types whose records people see only for their own units. */
    public Map<String, UnitField> limitedTypes() {
        return snapshot().unitFields().entrySet().stream().filter(entry -> entry.getValue().recordsByUnit())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    @BaobabHook(resource = "OrganizationSettings", event = HookEvent.AFTER_SAVE)
    public void settingsSaved(BaobabDocument ignored) {
        forget();
    }

    @BaobabHook(resource = "Responsibility", event = HookEvent.AFTER_SAVE)
    public void responsibilitySaved(BaobabDocument ignored) {
        forget();
    }

    @BaobabHook(resource = "Responsibility", event = HookEvent.AFTER_DELETE)
    public void responsibilityDeleted(BaobabDocument ignored) {
        forget();
    }

    /**
     * A unit field must be a Link to Organization Unit on the named type, or every list of that type would fail. Checked
     * when settings are saved, so a mistake is refused with a reason instead.
     */
    @BaobabHook(resource = "OrganizationSettings", event = HookEvent.BEFORE_SAVE)
    public void checkSettings(OrganizationSettings settings) {
        for (OrganizationUnitField row : settings.getUnitFields() == null ? List.<OrganizationUnitField>of() : settings.getUnitFields()) {
            String type = row.getDocumentType() == null ? "" : row.getDocumentType().trim();
            String field = row.getUnitField() == null ? "" : row.getUnitField().trim();
            BResourceDefinition definition = Baobab.meta().find(type).orElseThrow(() ->
                    new BaobabValidationException("Unit fields: there is no document type called \"" + type + "\"."));
            boolean link = definition.fields().stream().anyMatch(candidate -> candidate.fieldname().equals(field)
                    && candidate.fieldtype() == BFieldType.LINK && OrganizationDirectory.UNIT.equals(candidate.options()));
            if (!link) {
                throw new BaobabValidationException("Unit fields: " + type + " has no field \"" + field
                        + "\" that links to Organization Unit. Name one of its Link fields to Organization Unit.");
            }
        }
    }

    /** Sent to every server when organization settings or responsibilities change. */
    public static final String TOPIC = "organization.settings-changed";

    private void forget() {
        byTenant.clear();
        CommittedEffects.run(byTenant::clear);
        OrganizationChanges.tell(TOPIC);
    }

    @BaobabOnSiteEvent(TOPIC)
    void changedElsewhere(SiteEvent event) {
        byTenant.clear();   // also when sent from here: a folded message can stand for another server's change
    }

    private Snapshot snapshot() {
        String tenant = Baobab.tenant();
        Snapshot known = byTenant.get(tenant);
        if (known != null && System.currentTimeMillis() - known.readAt() < KEEP_MILLIS) return known;
        Snapshot fresh = Baobab.asSystem(this::read);
        byTenant.put(tenant, fresh);
        return fresh;
    }

    private Snapshot read() {
        List<Responsibility> duties = responsibilities.getList("Responsibility", List.of(), 500, 0);
        Map<String, UUID> ids = new ConcurrentHashMap<>();
        Map<UUID, String> names = new ConcurrentHashMap<>();
        List<UUID> leads = new ArrayList<>();
        Set<UUID> oneHolder = new HashSet<>();
        for (Responsibility duty : duties) {
            if (duty.getResponsibilityName() == null || duty.getId() == null) continue;
            UUID id = BaobabUuidUtils.toUuid(duty.getId());
            ids.put(duty.getResponsibilityName().trim().toLowerCase(Locale.ROOT), id);
            names.put(id, duty.getResponsibilityName());
            if (Boolean.TRUE.equals(duty.getOneHolder())) oneHolder.add(id);
            if (Boolean.TRUE.equals(duty.getLeadsUnit()) && !Boolean.FALSE.equals(duty.getIsActive())) leads.add(id);
        }
        OrganizationSettings settings = Baobab.single(OrganizationSettings.class);
        UUID manager = settings.getManagerResponsibility() != null ? settings.getManagerResponsibility() : ids.get(MANAGER.toLowerCase());
        if (manager != null && !leads.contains(manager)) leads.add(0, manager);
        UUID head = settings.getHeadResponsibility() != null ? settings.getHeadResponsibility() : ids.get(HEAD.toLowerCase());
        Map<String, UnitField> fields = new ConcurrentHashMap<>();
        for (OrganizationUnitField row : settings.getUnitFields() == null ? List.<OrganizationUnitField>of() : settings.getUnitFields()) {
            if (row.getDocumentType() == null || row.getUnitField() == null) continue;
            fields.put(row.getDocumentType().trim(), new UnitField(row.getDocumentType().trim(), row.getUnitField().trim(),
                    Boolean.TRUE.equals(row.getRecordsByUnit()), Boolean.TRUE.equals(row.getIncludeBelow())));
        }
        List<UUID> roleIds = (settings.getSeeEveryUnit() == null ? List.<OrganizationRole>of() : settings.getSeeEveryUnit()).stream()
                .map(OrganizationRole::getRole).filter(Objects::nonNull).toList();
        Set<String> roles = roleIds.isEmpty() ? Set.of() : Baobab.db().getList(Baobab.meta().getRequired("Role"),
                List.of(new FilterCriterion("id", SqlFilterOperator.IN, roleIds)), roleIds.size(), 0).stream()
                .map(BaobabDocument::getName).collect(Collectors.toUnmodifiableSet());
        return new Snapshot(System.currentTimeMillis(), manager, List.copyOf(leads), Set.copyOf(oneHolder), head, Map.copyOf(ids), Map.copyOf(names), Map.copyOf(fields), roles);
    }
}
