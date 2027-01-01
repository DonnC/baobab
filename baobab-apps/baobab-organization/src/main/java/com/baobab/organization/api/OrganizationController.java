package com.baobab.organization.api;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.organization.directory.OrganizationDirectory;
import com.baobab.organization.document.Assignment;
import com.baobab.organization.service.AssignmentService;
import java.math.BigDecimal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Who works where, over REST, as the caller: read permission on Assignment (write for transfer), and the caller's
 * record scope on Assignment, so someone limited to their own units sees only those people. Every answer is bounded:
 * a person's units, one page of people, at most 50 holders.
 */
@RestController
@RequestMapping("/api/organization")
public class OrganizationController {
    private final OrganizationDirectory directory;
    private final BaobabRecordAccess access;
    private final AssignmentService assignments;

    public OrganizationController(OrganizationDirectory directory, BaobabRecordAccess access, AssignmentService assignments) {
        this.directory = directory;
        this.access = access;
        this.assignments = assignments;
    }

    /** The caller's limits on Assignment, after checking they may read it at all. */
    private List<FilterCriterion> scope() {
        Baobab.requirePermission(OrganizationDirectory.ASSIGNMENT, BaobabRecordAccess.READ);
        return access.conditions(OrganizationDirectory.ASSIGNMENT, BaobabRecordAccess.READ);
    }

    /** Answers about a person only when the caller can see at least one of their assignments. */
    private void requireVisible(String person, List<FilterCriterion> scope) {
        if (!directory.anyAssignmentWithin(person, scope)) throw new BaobabNotFoundException("Person", person);
    }

    @GetMapping("/units-of")
    public Map<String, Object> unitsOf(@RequestParam String person) {
        requireVisible(person, scope());
        return Map.of("person", person, "units", directory.unitsOf(person).stream().map(UUID::toString).toList());
    }

    @GetMapping("/people")
    public List<OrganizationDirectory.Member> people(@RequestParam String unit,
                                                     @RequestParam(defaultValue = "false") boolean below,
                                                     @RequestParam(defaultValue = "50") int limit,
                                                     @RequestParam(defaultValue = "0") int offset) {
        return directory.people(unit, below, limit, offset, scope());
    }

    @GetMapping("/holders")
    public List<OrganizationDirectory.Member> holders(@RequestParam String unit, @RequestParam String responsibility) {
        return directory.holders(unit, responsibility, scope());
    }

    /** Everyone holding the responsibility in the unit, or in the nearest unit above that has holders. */
    @GetMapping("/nearest-holders")
    public Map<String, Object> nearestHolders(@RequestParam String unit, @RequestParam String responsibility) {
        return directory.nearestHolders(unit, responsibility, scope())
                .<Map<String, Object>>map(found -> Map.of("unit", found.unit(), "people", found.people(), "how", found.how()))
                .orElseGet(() -> Map.of("people", List.of(), "how", nobody("holds " + responsibility)));
    }

    /** Who may approve the amount for the unit: the first unit upwards where someone's approval limit covers it. */
    @GetMapping("/authority")
    public Map<String, Object> authority(@RequestParam String unit, @RequestParam BigDecimal amount) {
        OrganizationDirectory.checkAmount(amount);
        return directory.authorityFor(BaobabUuidUtils.toUuid(directory.unitId(unit)), amount, scope())
                .<Map<String, Object>>map(found -> Map.of("unit", found.unit(), "people", found.people(), "how", found.how()))
                .orElseGet(() -> Map.of("people", List.of(), "how", nobody("has an approval limit that covers " + amount.stripTrailingZeros().toPlainString())));
    }

    /** The person's superiors, nearest first, up to {@code levels} (at most 10). */
    @GetMapping("/superiors")
    public Map<String, Object> superiors(@RequestParam String person, @RequestParam(defaultValue = "3") int levels) {
        requireVisible(person, scope());
        return Map.of("person", person, "superiors", directory.superiorsOf(person, levels));
    }

    /** "Nobody …", or, for someone who sees only some units, "nobody you can see …": the answer may lie outside their view. */
    private String nobody(String what) {
        return scope().isEmpty() ? "Nobody in this unit or any unit above it " + what + "."
                : "Nobody you can see in this unit or above it " + what + ". Someone in a unit you can't see may.";
    }

    @GetMapping("/superior")
    public Map<String, Object> superior(@RequestParam String person) {
        requireVisible(person, scope());
        return directory.superiorOf(person)
                .<Map<String, Object>>map(found -> Map.of("person", person, "superior", found.email(), "how", found.how()))
                .orElseGet(() -> Map.of("person", person, "how", "No superior found: no Reports To, and no manager for their unit or any unit above."));
    }

    @GetMapping("/is-in")
    public Map<String, Object> isIn(@RequestParam String person, @RequestParam String unit,
                                    @RequestParam(defaultValue = "false") boolean below) {
        requireVisible(person, scope());
        return Map.of("person", person, "unit", unit, "in", directory.isIn(person, unit, below));
    }

    /** Body: {@code {"assignment": "ASG-00001", "unit": "UNIT-00004", "from": "2027-01-01"}}. */
    @PostMapping("/transfer")
    public Map<String, Object> transfer(@RequestBody Map<String, String> body) {
        Baobab.requirePermission(OrganizationDirectory.ASSIGNMENT, "WRITE");
        String name = body.get("assignment");
        Assignment old = assignments.getDocument(OrganizationDirectory.ASSIGNMENT, name == null ? "" : name)
                .filter(found -> access.allows(OrganizationDirectory.ASSIGNMENT, "WRITE", found))
                .orElseThrow(() -> new BaobabNotFoundException("Assignment", name));
        String from = body.get("from");
        Assignment next = directory.transfer(old.getName(), body.get("unit"), from == null || from.isBlank() ? null : LocalDate.parse(from));
        return Map.of("assignment", next.getName());
    }
}
