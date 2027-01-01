package com.baobab.organization.directory;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.tree.BaobabTrees;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.organization.access.OrganizationRecordScope;
import com.baobab.organization.document.Assignment;
import com.baobab.organization.document.OrganizationUnit;
import com.baobab.organization.service.AssignmentService;
import com.baobab.organization.service.OrganizationUnitService;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Who works where: a person's units, the people of a unit, the holders of a responsibility and someone's superior.
 * Reads run as the framework (other apps and workflows call them); the REST controller checks the caller first.
 *
 * <p>Every read is bounded and costs a fixed number of queries whatever the size of the organization: a person's
 * current assignments (at most {@value #MAX_PER_PERSON}), one page of a unit's people, and for a superior one read of
 * manager holders across the person's unit and every unit above it, found from the unit's tree path.</p>
 */
@Service
public class OrganizationDirectory {
    public static final String UNIT = "OrganizationUnit";
    public static final String ASSIGNMENT = "Assignment";
    public static final int MAX_PER_PERSON = 50;
    public static final int MAX_PAGE = 200;
    public static final int MAX_HOLDERS = 50;

    private final AssignmentService assignments;
    private final OrganizationUnitService units;
    private final OrganizationSettingsCache settings;
    /** Records by unit, asked lazily: it depends on this directory itself. */
    private final ObjectProvider<OrganizationRecordScope> scope;

    public OrganizationDirectory(AssignmentService assignments, OrganizationUnitService units, OrganizationSettingsCache settings,
                                 ObjectProvider<OrganizationRecordScope> scope) {
        this.assignments = assignments;
        this.units = units;
        this.settings = settings;
        this.scope = scope;
    }

    /** Someone's superior and how they were found, such as "Manager of the Finance department". */
    public record Superior(String email, String how) {
    }

    /** One person in a unit now, with what they hold there. */
    /** Who holds a responsibility, the unit they were found in, and how, such as "Review Committee of the Operations division, a unit above". */
    public record Holders(String unit, List<Member> people, String how) {}

    /** The people who may approve an amount, the unit they were found in, and how. */
    public record Authority(String unit, List<Member> people, String how) {}

    /** How many levels up {@link #superiorsOf(String, int)} goes at most. */
    public static final int MAX_LEVELS = 10;
    /** Responsibility and Assignment fields: an approval limit, and (on Responsibility) no limit at all. */
    public static final String LIMIT = "approval_limit";
    public static final String NO_LIMIT = "no_limit";

    public record Member(String assignment, String email, String unit, String responsibility, boolean primary, boolean acting) {
    }

    /** Filters for assignments current on {@code day}: started on or before it, not yet ended. */
    public static List<FilterCriterion> currentOn(LocalDate day) {
        return List.of(new FilterCriterion("from_date", SqlFilterOperator.LTE, day),
                FilterCriterion.anyOf(List.of(new FilterCriterion("to_date", SqlFilterOperator.EQ, null)),
                        List.of(new FilterCriterion("to_date", SqlFilterOperator.GT, day))));
    }

    /** The person's current assignments, primary first, then the oldest. */
    public List<Assignment> assignmentsOf(String email) {
        Optional<UUID> person = userId(email);
        if (person.isEmpty()) return List.of();
        List<FilterCriterion> filters = new ArrayList<>(currentOn(today()));
        filters.add(new FilterCriterion("person", SqlFilterOperator.EQ, person.get()));
        List<Assignment> found = new ArrayList<>(system(() -> assignments.getList(ASSIGNMENT, filters,
                ListOrder.ascending("from_date"), MAX_PER_PERSON, 0)));
        found.sort(Comparator.comparing((Assignment assignment) -> !Boolean.TRUE.equals(assignment.getIsPrimary())));
        return found;
    }

    /** Whether any of the person's current assignments passes {@code within}, such as a caller's record scope. */
    public boolean anyAssignmentWithin(String email, List<FilterCriterion> within) {
        if (within.isEmpty()) return true;
        Optional<UUID> person = userId(email);
        if (person.isEmpty()) return false;
        List<FilterCriterion> filters = new ArrayList<>(within);
        filters.addAll(currentOn(today()));
        filters.add(new FilterCriterion("person", SqlFilterOperator.EQ, person.get()));
        return !system(() -> assignments.getList(ASSIGNMENT, filters, 1, 0)).isEmpty();
    }

    /** Ids of the person's current units, primary first. */
    public List<UUID> unitsOf(String email) {
        return assignmentsOf(email).stream().map(Assignment::getUnit).filter(Objects::nonNull).distinct().toList();
    }

    /** Current people of a unit (and of every unit below it when {@code below}), a page at a time. */
    public List<Member> people(String unit, boolean below, int limit, int offset) {
        return people(unit, below, limit, offset, List.of());
    }

    /** As {@link #people(String, boolean, int, int)}, limited further by {@code within}, such as a caller's record scope. */
    public List<Member> people(String unit, boolean below, int limit, int offset, List<FilterCriterion> within) {
        UUID unitId = BaobabUuidUtils.toUuid(requireUnit(unit).getId());
        List<FilterCriterion> filters = new ArrayList<>(currentOn(today()));
        filters.addAll(within);
        filters.add(below ? new FilterCriterion("unit", SqlFilterOperator.DESCENDANT_OF_OR_SELF, unitId.toString())
                : new FilterCriterion("unit", SqlFilterOperator.EQ, unitId));
        List<Assignment> found = system(() -> assignments.getList(ASSIGNMENT, filters, ListOrder.ascending("from_date"),
                Math.max(1, Math.min(limit <= 0 ? 50 : limit, MAX_PAGE)), Math.max(0, offset)));
        return members(found);
    }

    /** Current holders of a responsibility for one unit, acting holders first. */
    public List<Member> holders(String unit, String responsibility) {
        return holders(unit, responsibility, List.of());
    }

    /** As {@link #holders(String, String)}, limited further by {@code within}, such as a caller's record scope. */
    public List<Member> holders(String unit, String responsibility, List<FilterCriterion> within) {
        UUID unitId = BaobabUuidUtils.toUuid(requireUnit(unit).getId());
        UUID duty = settings.responsibilityId(responsibility)
                .orElseThrow(() -> new BaobabNotFoundException("Responsibility", responsibility));
        return members(holdersIn(List.of(unitId), duty, within).stream()
                .sorted(Comparator.comparing((Assignment assignment) -> !Boolean.TRUE.equals(assignment.getIsActing()))).toList());
    }

    /**
     * Who the person reports to, stopping at the first answer: the Reports To on their primary assignment; the manager
     * of that unit (not themselves; an acting manager first); the manager of the nearest unit above that has one; the
     * Reports To on their user record. Empty when none of these gives anyone.
     */
    public Optional<Superior> superiorOf(String email) {
        String person = normal(email);
        List<Assignment> current = assignmentsOf(person);
        if (!current.isEmpty()) {
            Assignment primary = current.get(0);
            if (primary.getReportsTo() != null) {
                Optional<String> named = emailOf(primary.getReportsTo()).filter(other -> !other.equals(person));
                if (named.isPresent()) return Optional.of(new Superior(named.get(), "Reports To on their assignment"));
            }
            List<UUID> leads = settings.leadIds();
            if (!leads.isEmpty() && primary.getUnit() != null) {
                Optional<Superior> found = nearestHolder(primary.getUnit(), leads, person, "Manager");
                if (found.isPresent()) return found;
            }
        }
        return userId(person).flatMap(id -> system(() -> Baobab.db().getDocumentById(Baobab.meta().getRequired("User"), id)))
                .map(user -> user.fieldValue("reports_to")).flatMap(BaobabUuidUtils::parseUuid).flatMap(this::emailOf)
                .filter(other -> !other.equals(person))
                .map(other -> new Superior(other, "Reports To on their user record"));
    }

    /**
     * The holder of {@code duty} for {@code unit}, or for the nearest unit above it that has one, leaving out
     * {@code except}; acting holders first. Two queries: the unit's place in the tree, then every holder along it.
     */
    public Optional<Superior> nearestHolder(UUID unit, UUID duty, String except, String dutyLabel) {
        return nearestHolder(unit, List.of(duty), except, dutyLabel);
    }

    /** As {@link #nearestHolder(UUID, UUID, String, String)}, for anyone holding one of several responsibilities. */
    public Optional<Superior> nearestHolder(UUID unit, List<UUID> duties, String except, String dutyLabel) {
        List<UUID> line = lineUp(unit);
        Map<UUID, String> names = new HashMap<>();
        Map<UUID, List<Assignment>> byUnit = new LinkedHashMap<>();
        for (Assignment holder : holdersIn(line, duties, List.of())) byUnit.computeIfAbsent(holder.getUnit(), key -> new ArrayList<>()).add(holder);
        Map<UUID, String> emails = emails(byUnit.values().stream().flatMap(List::stream).map(Assignment::getPerson).toList());
        for (int index = 0; index < line.size(); index++) {
            UUID at = line.get(index);
            List<Assignment> holders = new ArrayList<>(byUnit.getOrDefault(at, List.of()));
            holders.sort(Comparator.comparing((Assignment assignment) -> !Boolean.TRUE.equals(assignment.getIsActing())));
            for (Assignment holder : holders) {
                String email = emails.get(holder.getPerson());
                if (email == null || email.equals(except)) continue;
                String unitName = names.computeIfAbsent(at, this::unitTitle);
                String held = duties.size() > 1 ? settings.responsibilityName(holder.getResponsibility()).orElse(dutyLabel) : dutyLabel;
                return Optional.of(new Superior(email, (Boolean.TRUE.equals(holder.getIsActing()) ? "Acting " + held.toLowerCase()
                        : held) + " of " + unitName + (index == 0 ? "" : ", a unit above")));
            }
        }
        return Optional.empty();
    }

    /**
     * Everyone who holds a responsibility in the unit now, or, when nobody there does, in the nearest unit above that
     * has holders; acting holders first. Such as a review committee of a department, else of the division above. Empty when no unit
     * up the line has any. Two queries: the unit's place in the tree, then the holders along it.
     */
    public Optional<Holders> nearestHolders(String unit, String responsibility) {
        return nearestHolders(unit, responsibility, List.of());
    }

    /** As {@link #nearestHolders(String, String)}, limited further by {@code within}, such as a caller's record scope. */
    public Optional<Holders> nearestHolders(String unit, String responsibility, List<FilterCriterion> within) {
        UUID duty = settings.responsibilityId(responsibility).orElseThrow(() -> new BaobabNotFoundException("Responsibility", responsibility));
        return nearestHolders(BaobabUuidUtils.toUuid(requireUnit(unit).getId()), duty, within);
    }

    /** As {@link #nearestHolders(String, String)}, by ids. One query per unit up the line, nearest first. */
    public Optional<Holders> nearestHolders(UUID unit, UUID duty, List<FilterCriterion> within) {
        List<UUID> line = lineUp(unit);
        String dutyName = settings.responsibilityName(duty).orElse("Holders");
        for (int index = 0; index < line.size(); index++) {
            List<Assignment> found = new ArrayList<>(holdersIn(List.of(line.get(index)), duty, within, MAX_PAGE));
            if (found.isEmpty()) continue;
            found.sort(Comparator.comparing((Assignment assignment) -> !Boolean.TRUE.equals(assignment.getIsActing())));
            String unitName = unitTitle(line.get(index));
            return Optional.of(new Holders(unitName, members(found), dutyName + " of " + unitName + (index == 0 ? "" : ", a unit above")));
        }
        return Optional.empty();
    }

    /** The largest amount {@link #authorityFor} accepts: 18 whole digits and 6 decimals, never negative. */
    public static void checkAmount(BigDecimal amount) {
        if (amount == null) throw new BaobabValidationException("Give the amount to approve.");
        if (amount.signum() < 0) throw new BaobabValidationException("The amount can't be negative.");
        if (amount.scale() > 6 || amount.precision() - amount.scale() > 18)
            throw new BaobabValidationException("The amount can have at most 18 whole digits and 6 decimals.");
    }

    /**
     * The people who may approve {@code amount} for the unit: from the unit upwards, the first unit where someone's
     * approval limit covers it. A person's limit is their assignment's own Approval Limit when set, else their
     * responsibility's; a responsibility marked No Limit covers any amount. Acting holders first. Empty when nobody up
     * the line may approve it.
     */
    public Optional<Authority> authorityFor(String unit, BigDecimal amount) {
        return authorityFor(BaobabUuidUtils.toUuid(requireUnit(unit).getId()), amount, List.of());
    }

    /**
     * As {@link #authorityFor(String, BigDecimal)}, by id and limited further by {@code within}. Up the line one unit at
     * a time, nearest first, with the amount in the query: responsibilities whose limit covers it (for people without
     * their own limit), and people whose own limit covers it.
     */
    public Optional<Authority> authorityFor(UUID unit, BigDecimal amount, List<FilterCriterion> within) {
        checkAmount(amount);
        Map<UUID, Limit> duties = limits();
        List<UUID> covering = duties.entrySet().stream().filter(entry -> entry.getValue().covers(amount)).map(Map.Entry::getKey).toList();
        List<UUID> line = lineUp(unit);
        for (int index = 0; index < line.size(); index++) {
            List<UUID> here = List.of(line.get(index));
            List<Assignment> found = new ArrayList<>();
            if (!covering.isEmpty()) {
                List<FilterCriterion> byDuty = new ArrayList<>(within);
                byDuty.add(new FilterCriterion(LIMIT, SqlFilterOperator.EQ, null));
                found.addAll(holdersIn(here, covering, byDuty));
            }
            List<FilterCriterion> own = new ArrayList<>(within);
            own.add(new FilterCriterion(LIMIT, SqlFilterOperator.GTE, amount));
            found.addAll(holdersIn(here, (UUID) null, own, MAX_PAGE));
            if (found.isEmpty()) continue;
            found.sort(Comparator.comparing((Assignment assignment) -> !Boolean.TRUE.equals(assignment.getIsActing())));
            Assignment first = found.get(0);
            Limit limit = first.getApprovalLimit() != null ? new Limit(first.getApprovalLimit(), false) : duties.get(first.getResponsibility());
            String unitName = unitTitle(line.get(index));
            String duty = first.getResponsibility() == null ? "Approver" : settings.responsibilityName(first.getResponsibility()).orElse("Approver");
            return Optional.of(new Authority(unitName, members(found), duty + " of " + unitName + (index == 0 ? "" : ", a unit above")
                    + (limit == null || limit.unlimited() ? ", with no approval limit" : ", whose approval limit of "
                    + limit.amount().stripTrailingZeros().toPlainString() + " covers " + amount.stripTrailingZeros().toPlainString())));
        }
        return Optional.empty();
    }

    private record Limit(BigDecimal amount, boolean unlimited) {
        boolean covers(BigDecimal wanted) {
            return unlimited || amount != null && amount.compareTo(wanted) >= 0;
        }
    }

    /** Active responsibilities that carry an approval limit, or no limit. One small read. */
    private Map<UUID, Limit> limits() {
        BResourceDefinition definition = Baobab.meta().getRequired("Responsibility");
        Map<UUID, Limit> limits = new HashMap<>();
        for (BaobabDocument duty : system(() -> Baobab.db().getList(definition,
                List.of(new FilterCriterion("is_active", SqlFilterOperator.EQ, true)), MAX_PAGE, 0))) {
            boolean unlimited = Boolean.TRUE.equals(duty.fieldValue(NO_LIMIT)) || "1".equals(String.valueOf(duty.fieldValue(NO_LIMIT)));
            Object amount = duty.fieldValue(LIMIT);
            if (unlimited || amount != null) limits.put(BaobabUuidUtils.toUuid(duty.getId()),
                    new Limit(amount == null ? null : new BigDecimal(amount.toString()), unlimited));
        }
        return limits;
    }

    /**
     * The person's superiors, nearest first: their superior, that person's superior, and so on, up to {@code levels}
     * (at most {@value #MAX_LEVELS}). Stops early when someone has no superior or the chain comes back to someone already
     * in it.
     */
    public List<Superior> superiorsOf(String email, int levels) {
        int wanted = Math.max(1, Math.min(levels, MAX_LEVELS));
        List<Superior> chain = new ArrayList<>();
        Set<String> seen = new HashSet<>(List.of(normal(email)));
        String current = normal(email);
        while (chain.size() < wanted) {
            Optional<Superior> next = superiorOf(current);
            if (next.isEmpty() || !seen.add(next.get().email())) break;
            chain.add(next.get());
            current = next.get().email();
        }
        return chain;
    }

    /** Whether the person is assigned to the unit now (or, with {@code below}, to a unit under it). */
    public boolean isIn(String email, String unit, boolean below) {
        UUID target = BaobabUuidUtils.toUuid(requireUnit(unit).getId());
        List<UUID> mine = unitsOf(email);
        if (mine.contains(target)) return true;
        if (!below) return false;
        return mine.stream().anyMatch(own -> lineUp(own).contains(target));
    }

    /**
     * Moves someone to another unit from a date: the assignment ends the day before {@code from} and a new one starts
     * on it, with the same responsibility, primary tick and Reports To. Both saves follow the usual rules, together.
     */
    @Transactional
    public Assignment transfer(String assignmentName, String toUnit, LocalDate from) {
        Assignment old = assignments.getDocument(ASSIGNMENT, assignmentName)
                .orElseThrow(() -> new BaobabNotFoundException("Assignment", assignmentName));
        LocalDate start = from == null ? today() : from;
        if (old.getToDate() != null && (!old.getToDate().isAfter(today()) || !old.getToDate().isAfter(start))) {
            throw new BaobabValidationException("This assignment ends on " + old.getToDate() + ". "
                    + "Ended assignments stay as they are; create a new assignment instead.");
        }
        if (old.getFromDate() != null && !start.isAfter(old.getFromDate())) {
            throw new BaobabValidationException("The transfer must start after " + old.getFromDate() + ", when this assignment began.");
        }
        UUID unit = BaobabUuidUtils.toUuid(requireUnit(toUnit).getId());
        if (unit.equals(old.getUnit())) throw new BaobabValidationException("The person is already in that unit.");
        // Every rule this transfer touches, taken up front in one order, so two crossed transfers wait instead of
        // each holding one and waiting for the other.
        TreeSet<String> keys = new TreeSet<>();
        if (Boolean.TRUE.equals(old.getIsPrimary())) keys.add("organization-primary:" + old.getPerson());
        if (old.getResponsibility() != null) {
            keys.add("organization-holder:" + old.getUnit() + ":" + old.getResponsibility());
            keys.add("organization-holder:" + unit + ":" + old.getResponsibility());
        }
        keys.forEach(key -> Baobab.db().lockUntilCommit(key));
        // The new unit is judged by the person's units before the old assignment ends.
        return scope.getObject().withUnitJudgedNow(ASSIGNMENT, unit, () -> move(old, unit, start));
    }

    private Assignment move(Assignment old, UUID unit, LocalDate start) {
        LocalDate plannedEnd = old.getToDate();
        old.setToDate(start);
        assignments.save(old);
        Assignment next = new Assignment();
        next.setPerson(old.getPerson());
        next.setUnit(unit);
        next.setResponsibility(old.getResponsibility());
        next.setIsPrimary(old.getIsPrimary());
        next.setIsActing(old.getIsActing());
        next.setReportsTo(old.getReportsTo());
        next.setFromDate(start);
        next.setToDate(plannedEnd);
        return assignments.save(next);
    }

    /** The unit, then every unit above it, nearest first. */
    public List<UUID> lineUp(UUID unit) {
        List<UUID> line = new ArrayList<>();
        line.add(unit);
        List<BaobabTrees.Ancestor> above = system(() -> Baobab.tree(UNIT).ancestors(unit.toString()));
        for (int index = above.size() - 1; index >= 0; index--) line.add(BaobabUuidUtils.toUuid(above.get(index).id()));
        return line;
    }

    private List<Assignment> holdersIn(Collection<UUID> unitIds, UUID duty, List<FilterCriterion> within) {
        return holdersIn(unitIds, duty, within, MAX_HOLDERS);
    }

    private List<Assignment> holdersIn(Collection<UUID> unitIds, UUID duty, List<FilterCriterion> within, int limit) {
        if (unitIds.isEmpty()) return List.of();
        List<FilterCriterion> filters = new ArrayList<>(currentOn(today()));
        filters.addAll(within);
        if (duty != null) filters.add(new FilterCriterion("responsibility", SqlFilterOperator.EQ, duty));
        filters.add(new FilterCriterion("unit", SqlFilterOperator.IN, List.copyOf(unitIds)));
        return system(() -> assignments.getList(ASSIGNMENT, filters, ListOrder.ascending("from_date"), limit, 0));
    }

    /** Current assignments along the units holding any of the responsibilities. */
    private List<Assignment> holdersIn(Collection<UUID> unitIds, List<UUID> duties, List<FilterCriterion> within) {
        if (unitIds.isEmpty() || duties.isEmpty()) return List.of();
        List<FilterCriterion> filters = new ArrayList<>(currentOn(today()));
        filters.addAll(within);
        filters.add(new FilterCriterion("responsibility", SqlFilterOperator.IN, duties));
        filters.add(new FilterCriterion("unit", SqlFilterOperator.IN, List.copyOf(unitIds)));
        return system(() -> assignments.getList(ASSIGNMENT, filters, ListOrder.ascending("from_date"), MAX_PAGE, 0));
    }

    private List<Member> members(List<Assignment> found) {
        Map<UUID, String> emails = emails(found.stream().map(Assignment::getPerson).toList());
        Map<UUID, String> duties = new HashMap<>();
        List<Member> members = new ArrayList<>();
        for (Assignment assignment : found) {
            String duty = assignment.getResponsibility() == null ? null
                    : duties.computeIfAbsent(assignment.getResponsibility(), id -> settings.responsibilityName(id).orElse(null));
            members.add(new Member(assignment.getName(), emails.get(assignment.getPerson()), String.valueOf(assignment.getUnit()), duty,
                    Boolean.TRUE.equals(assignment.getIsPrimary()), Boolean.TRUE.equals(assignment.getIsActing())));
        }
        return members;
    }

    /** A person's email from an email or a User id, such as a record's owner; empty when neither finds anyone. */
    public Optional<String> personOf(String emailOrUserId) {
        if (emailOrUserId == null || emailOrUserId.isBlank()) return Optional.empty();
        if (emailOrUserId.contains("@")) return Optional.of(normal(emailOrUserId));
        return BaobabUuidUtils.parseUuid(emailOrUserId).flatMap(this::emailOf);
    }

    /** The id of a unit named by its name, code or id. */
    public String unitId(String nameOrId) {
        return String.valueOf(requireUnit(nameOrId).getId());
    }

    private OrganizationUnit requireUnit(String nameOrId) {
        if (nameOrId == null || nameOrId.isBlank()) throw new BaobabValidationException("Name the unit.");
        return system(() -> units.getDocument(UNIT, nameOrId.trim())
                .or(() -> BaobabUuidUtils.parseUuid(nameOrId).flatMap(id -> units.getList(UNIT,
                        List.of(new FilterCriterion("id", SqlFilterOperator.EQ, id)), 1, 0).stream().findFirst()))
                .or(() -> units.getList(UNIT, List.of(new FilterCriterion("code", SqlFilterOperator.EQ, nameOrId.trim())), 1, 0).stream().findFirst()))
                .orElseThrow(() -> new BaobabNotFoundException("Organization Unit", nameOrId));
    }

    private String unitTitle(UUID id) {
        return system(() -> units.getList(UNIT, List.of(new FilterCriterion("id", SqlFilterOperator.EQ, id)), 1, 0))
                .stream().findFirst().map(OrganizationUnit::getUnitName).orElse("a unit");
    }

    private Optional<UUID> userId(String email) {
        if (email == null || email.isBlank()) return Optional.empty();
        return users(List.of(new FilterCriterion("email", SqlFilterOperator.EQ, normal(email))), 1).stream().findFirst()
                .map(user -> BaobabUuidUtils.toUuid(user.getId()));
    }

    private Optional<String> emailOf(UUID id) {
        return Optional.ofNullable(emails(List.of(id)).get(id));
    }

    private Map<UUID, String> emails(Collection<UUID> ids) {
        List<UUID> wanted = ids.stream().filter(Objects::nonNull).distinct().toList();
        Map<UUID, String> emails = new HashMap<>();
        if (wanted.isEmpty()) return emails;
        for (BaobabDocument user : users(List.of(new FilterCriterion("id", SqlFilterOperator.IN, wanted)), wanted.size())) {
            Object email = user.fieldValue("email");
            if (email != null) emails.put(BaobabUuidUtils.toUuid(user.getId()), normal(email.toString()));
        }
        return emails;
    }

    private List<? extends BaobabDocument> users(List<FilterCriterion> filters, int limit) {
        BResourceDefinition user = Baobab.meta().getRequired("User");
        return system(() -> Baobab.db().getList(user, filters, limit, 0));
    }

    private static <T> T system(Supplier<T> work) {
        return Baobab.asSystem(work);
    }

    static String normal(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static LocalDate today() {
        return LocalDate.now();
    }
}
