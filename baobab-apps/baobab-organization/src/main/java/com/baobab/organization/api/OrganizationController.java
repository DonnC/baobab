package com.baobab.organization.api;

import com.baobab.core.Baobab;
import com.baobab.organization.directory.OrganizationDirectory;
import com.baobab.organization.document.Assignment;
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
 * Who works where, over REST. Each read needs read permission on Assignment (and transfer needs write), the same as
 * opening those records in Desk. Every answer is bounded: a person's units, one page of people, at most 50 holders.
 */
@RestController
@RequestMapping("/api/organization")
public class OrganizationController {
    private final OrganizationDirectory directory;

    public OrganizationController(OrganizationDirectory directory) {
        this.directory = directory;
    }

    @GetMapping("/units-of")
    public Map<String, Object> unitsOf(@RequestParam String person) {
        Baobab.requirePermission(OrganizationDirectory.ASSIGNMENT, "READ");
        return Map.of("person", person, "units", directory.unitsOf(person).stream().map(UUID::toString).toList());
    }

    @GetMapping("/people")
    public List<OrganizationDirectory.Member> people(@RequestParam String unit,
                                                     @RequestParam(defaultValue = "false") boolean below,
                                                     @RequestParam(defaultValue = "50") int limit,
                                                     @RequestParam(defaultValue = "0") int offset) {
        Baobab.requirePermission(OrganizationDirectory.ASSIGNMENT, "READ");
        return directory.people(unit, below, limit, offset);
    }

    @GetMapping("/holders")
    public List<OrganizationDirectory.Member> holders(@RequestParam String unit, @RequestParam String responsibility) {
        Baobab.requirePermission(OrganizationDirectory.ASSIGNMENT, "READ");
        return directory.holders(unit, responsibility);
    }

    @GetMapping("/superior")
    public Map<String, Object> superior(@RequestParam String person) {
        Baobab.requirePermission(OrganizationDirectory.ASSIGNMENT, "READ");
        return directory.superiorOf(person)
                .<Map<String, Object>>map(found -> Map.of("person", person, "superior", found.email(), "how", found.how()))
                .orElseGet(() -> Map.of("person", person, "how", "No superior found: no Reports To, and no manager for their unit or any unit above."));
    }

    @GetMapping("/is-in")
    public Map<String, Object> isIn(@RequestParam String person, @RequestParam String unit,
                                    @RequestParam(defaultValue = "false") boolean below) {
        Baobab.requirePermission(OrganizationDirectory.ASSIGNMENT, "READ");
        return Map.of("person", person, "unit", unit, "in", directory.isIn(person, unit, below));
    }

    /** Body: {@code {"assignment": "ASG-00001", "unit": "UNIT-00004", "from": "2027-01-01"}}. */
    @PostMapping("/transfer")
    public Map<String, Object> transfer(@RequestBody Map<String, String> body) {
        Baobab.requirePermission(OrganizationDirectory.ASSIGNMENT, "WRITE");
        String from = body.get("from");
        Assignment next = directory.transfer(body.get("assignment"), body.get("unit"),
                from == null || from.isBlank() ? null : LocalDate.parse(from));
        return Map.of("assignment", next.getName());
    }
}
