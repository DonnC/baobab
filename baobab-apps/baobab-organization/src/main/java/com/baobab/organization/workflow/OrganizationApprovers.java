package com.baobab.organization.workflow;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.workflow.WorkflowApprovers;
import com.baobab.organization.directory.OrganizationDirectory;
import com.baobab.organization.directory.OrganizationSettingsCache;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;
import java.util.ArrayList;
import com.baobab.core.utils.BaobabUuidUtils;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Approvers a workflow step can pick, all answered by {@link OrganizationDirectory}, which any app may call directly:
 * the manager or head of the request's unit, everyone holding a responsibility there (a committee), the holder of a
 * responsibility in a chosen unit, the first person whose approval limit covers an amount, and a superior several
 * levels up.
 */
@Configuration
public class OrganizationApprovers {

    private static final int MAX_UNITS_LISTED = 100;
    private static final int MAX_VARIANTS = 1000;

    @Bean
    WorkflowApprovers unitManager(UnitPeople people, OrganizationSettingsCache settings) {
        return new WorkflowApprovers() {
            public String name() { return "organization.unit-manager"; }
            public String label() { return "Manager of the request's unit"; }
            public String description() { return "The Manager of the unit on the request; if it has none, the Manager of the nearest unit above."; }
            public List<String> approvers(BaobabDocument record) { return people.leaderFor(record); }
        };
    }

    @Bean
    WorkflowApprovers unitHead(UnitPeople people, OrganizationSettingsCache settings) {
        return new WorkflowApprovers() {
            public String name() { return "organization.unit-head"; }
            public String label() { return "Head of the request's unit"; }
            public String description() { return "The Head of the unit on the request; if it has none, the Head of the nearest unit above."; }
            public List<String> approvers(BaobabDocument record) { return people.holderFor(record, settings.headId(), "Head"); }
        };
    }

    /** {@code organization.unit-holders:Review Committee}: a committee of the request's unit, or of the nearest unit above. */
    @Bean
    WorkflowApprovers unitHolders(UnitPeople people, OrganizationDirectory directory, OrganizationSettingsCache settings) {
        return new WorkflowApprovers() {
            public String name() { return "organization.unit-holders"; }
            public String label() { return "Everyone holding a responsibility in the request's unit"; }
            public String description() { return "Pick the responsibility, such as Review Committee. Use with \"how many\" for 2 of 5."; }
            public List<Variant> variants(String documentType) {
                return responsibilities().stream().map(duty -> new Variant(duty, duty + " of the request's unit",
                        "Everyone holding " + duty + " in the unit on the request; if nobody there does, in the nearest unit above.")).toList();
            }
            public List<String> approvers(BaobabDocument record) { return List.of(); }
            public List<String> approvers(BaobabDocument record, String responsibility) {
                Optional<UUID> unit = people.unitOf(record);
                Optional<UUID> duty = settings.responsibilityId(responsibility);
                if (unit.isEmpty() || duty.isEmpty()) return List.of();
                return directory.nearestHolders(unit.get(), duty.get(), List.of())
                        .map(found -> found.people().stream().map(OrganizationDirectory.Member::email).toList()).orElse(List.of());
            }
        };
    }

    /**
     * {@code organization.field-manager:receiving_branch}: whoever leads the unit named in another Link field of the
     * request, such as the receiving branch of a transfer, or the nearest unit above it with a leader.
     */
    @Bean
    WorkflowApprovers fieldManager(OrganizationDirectory directory, OrganizationSettingsCache settings) {
        return new WorkflowApprovers() {
            public String name() { return "organization.field-manager"; }
            public String label() { return "Manager of the unit in a field"; }
            public String description() { return "Pick a unit field on the request, such as Receiving Branch, for requests between two units."; }
            public List<Variant> variants(String documentType) {
                if (documentType == null) return List.of();
                return Baobab.meta().find(documentType).map(definition -> definition.fields().stream()
                        .filter(field -> field.fieldtype() == BFieldType.LINK && OrganizationDirectory.UNIT.equals(field.options()))
                        .map(field -> new Variant(field.fieldname(), "Manager of the " + fieldLabel(field.label(), field.fieldname()),
                                "Whoever leads the unit in " + fieldLabel(field.label(), field.fieldname())
                                        + "; if it has nobody, the nearest unit above."))
                        .toList()).orElse(List.of());
            }
            public List<String> approvers(BaobabDocument record) { return List.of(); }
            public List<String> approvers(BaobabDocument record, String field) {
                Optional<UUID> unit = BaobabUuidUtils.parseUuid(record.fieldValue(field));
                if (unit.isEmpty() || settings.leadIds().isEmpty()) return List.of();
                return directory.nearestHolder(unit.get(), settings.leadIds(), null, "Manager").map(found -> List.of(found.email())).orElse(List.of());
            }
        };
    }

    /** {@code organization.unit-holder:UNIT-00007/Head}: the holder of a responsibility in one chosen unit, whatever the request's unit. */
    @Bean
    WorkflowApprovers namedUnitHolder(OrganizationDirectory directory, OrganizationSettingsCache settings) {
        return new WorkflowApprovers() {
            public String name() { return "organization.unit-holder"; }
            public String label() { return "A responsibility in a chosen unit"; }
            public String description() { return "Such as the Head of Finance or Head Office's Review Committee, whichever unit the request comes from."; }
            public List<Variant> variants(String documentType) {
                List<Variant> variants = new ArrayList<>();
                List<String> duties = responsibilities();
                for (BaobabDocument unit : groupUnits())
                    for (String duty : duties) {
                        if (variants.size() >= MAX_VARIANTS) return variants;
                        boolean one = settings.oneHolder(duty);
                        variants.add(new Variant(unit.getName() + "/" + duty, duty + " of " + unit.fieldValue("unit_name"),
                                (one ? "The " + duty + " of " + unit.fieldValue("unit_name") + " (an acting holder first)"
                                        : "Everyone holding " + duty + " in " + unit.fieldValue("unit_name"))
                                        + ", whichever unit the request comes from."));
                    }
                return variants;
            }
            public List<String> approvers(BaobabDocument record) { return List.of(); }
            public List<String> approvers(BaobabDocument record, String variant) {
                int slash = variant.lastIndexOf('/');
                if (slash <= 0) return List.of();
                String duty = variant.substring(slash + 1);
                // A one-holder responsibility gives its holder; any other, such as a committee, gives everyone holding it there.
                return directory.holders(variant.substring(0, slash), duty).stream()
                        .map(OrganizationDirectory.Member::email).limit(settings.oneHolder(duty) ? 1 : Long.MAX_VALUE).toList();
            }
        };
    }

    /** {@code organization.authority:amount}: the first people, from the request's unit upwards, whose limit covers the amount field. */
    @Bean
    WorkflowApprovers authority(UnitPeople people, OrganizationDirectory directory) {
        return new WorkflowApprovers() {
            public String name() { return "organization.authority"; }
            public String label() { return "Whoever may approve the amount"; }
            public String description() { return "From the request's unit upwards, the first person whose approval limit covers the amount."; }
            public List<Variant> variants(String documentType) {
                if (documentType == null) return List.of();
                return Baobab.meta().find(documentType).map(definition -> definition.fields().stream()
                        .filter(field -> field.fieldtype() == BFieldType.FLOAT || field.fieldtype() == BFieldType.INT)
                        .map(field -> new Variant(field.fieldname(), "Whoever may approve the " + fieldLabel(field.label(), field.fieldname()),
                                "From the request's unit upwards, the first person whose approval limit covers the " + fieldLabel(field.label(), field.fieldname())
                                        + ". Set limits on Responsibilities, or on one Assignment."))
                        .toList()).orElse(List.of());
            }
            public List<String> approvers(BaobabDocument record) { return List.of(); }
            public List<String> approvers(BaobabDocument record, String field) {
                Optional<UUID> unit = people.unitOf(record);
                Object value = record.fieldValue(field);
                if (unit.isEmpty() || value == null || value.toString().isBlank()) return List.of();
                return directory.authorityFor(unit.get(), new BigDecimal(value.toString()), List.of())
                        .map(found -> found.people().stream().map(OrganizationDirectory.Member::email).toList()).orElse(List.of());
            }
        };
    }

    /** {@code organization.superior-level:2}: the superior of the maker's superior, and so on. */
    @Bean
    WorkflowApprovers superiorLevel(OrganizationDirectory directory) {
        return new WorkflowApprovers() {
            public String name() { return "organization.superior-level"; }
            public String label() { return "A superior several levels up"; }
            public String description() { return "The superior of the request's owner, a chosen number of levels up."; }
            public List<Variant> variants(String documentType) {
                return List.of(2, 3, 4).stream().map(level -> new Variant(String.valueOf(level), "Superior " + level + " levels up",
                        "Goes up " + level + " levels from the person who made the request: their superior's superior"
                                + (level > 2 ? ", and so on" : "") + ".")).toList();
            }
            public List<String> approvers(BaobabDocument record) { return List.of(); }
            public List<String> approvers(BaobabDocument record, String levels) {
                int wanted;
                try { wanted = Integer.parseInt(levels.trim()); } catch (NumberFormatException wrong) { return List.of(); }
                Optional<String> maker = directory.personOf(record.getOwner());
                if (maker.isEmpty()) return List.of();
                List<OrganizationDirectory.Superior> chain = directory.superiorsOf(maker.get(), wanted);
                return chain.size() == Math.min(wanted, OrganizationDirectory.MAX_LEVELS) ? List.of(chain.getLast().email()) : List.of();
            }
        };
    }

    private static String fieldLabel(String label, String fieldname) {
        return (label == null || label.isBlank() ? fieldname : label).toLowerCase(Locale.ROOT);
    }

    private static List<String> responsibilities() {
        return Baobab.asSystem(() -> Baobab.db().getList(Baobab.meta().getRequired("Responsibility"),
                List.of(new FilterCriterion("is_active", SqlFilterOperator.EQ, true)), ListOrder.ascending("responsibility_name"), 200, 0))
                .stream().map(duty -> String.valueOf(duty.fieldValue("responsibility_name"))).toList();
    }

    /** Group units (head office, regions, departments), the usual homes of a fixed approver; at most 100 listed. */
    private static List<? extends BaobabDocument> groupUnits() {
        return Baobab.asSystem(() -> Baobab.db().getList(Baobab.meta().getRequired(OrganizationDirectory.UNIT),
                List.of(new FilterCriterion("is_group", SqlFilterOperator.EQ, true)), ListOrder.ascending("unit_name"), MAX_UNITS_LISTED, 0));
    }
}
