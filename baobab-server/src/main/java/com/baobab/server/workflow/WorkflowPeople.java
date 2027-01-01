package com.baobab.server.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabWorkflowException;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.workflow.Gate;
import com.baobab.core.workflow.WorkflowSuperiors;
import com.baobab.core.workflow.GateEvaluator;
import com.baobab.core.workflow.WorkflowTeams;
import java.util.Collection;
import java.util.Collections;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import com.baobab.core.workflow.BaobabWorkflows;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Who belongs to an approver pool. When a step opens, each pool is remembered as the people in it then (minus the
 * maker and anyone who approved an earlier level of the same submission), up to {@link #REMEMBERED} people; a larger
 * role stays open and is checked when someone acts. Scopes narrow both.
 */
@Component
class WorkflowPeople {
    static final int REMEMBERED = 1000;
    static final int MAX_RULE_PEOPLE = 200;

    private final JdbcTemplate jdbc;
    private final BaobabDB db;
    private final GenericDocumentService documents;
    private final WorkflowCatalog catalog;

    private final WorkflowSuperiors superiors;
    private final WorkflowTeams teams;

    WorkflowPeople(JdbcTemplate jdbc, BaobabDB db, GenericDocumentService documents, WorkflowCatalog catalog,
            ObjectProvider<WorkflowSuperiors> declared,
            ObjectProvider<WorkflowTeams> declaredTeams) {
        WorkflowSuperiors app = declared.orderedStream().findFirst().orElse(null);
        this.superiors = app != null ? app : this::reportsTo;
        WorkflowTeams appTeams = declaredTeams.orderedStream().findFirst().orElse(null);
        // Baobab's own team: the people who report to the superior.
        this.teams = appTeams != null ? appTeams : (superior, person) -> superiorOf(normal(person)).map(normal(superior)::equals).orElse(false);
        this.jdbc = jdbc;
        this.db = db;
        this.documents = documents;
        this.catalog = catalog;
    }

    /** The people of one leaf when a step opens: emails, or null for a role too large to remember. */
    Set<String> remember(Gate.Leaf leaf, BaobabDocument record, Set<String> excluded, String maker) {
        Set<String> people = switch (leaf.pool()) {
            case MANAGER -> ("maker".equals(leaf.value()) ? Optional.ofNullable(maker).filter(m -> !m.isBlank()).map(WorkflowPeople::normal)
                    : fieldUser(record, leaf.value())).flatMap(this::superiorOf).map(Set::of).orElse(Set.of());
            case ROLE -> roleMembers(leaf.value());
            case USER -> Set.of(normal(leaf.value()));
            case FIELD -> fieldUser(record, leaf.value()).map(Set::of).orElse(Set.of());
            case RULE -> ruleUsers(leaf.value(), record);
        };
        if (people == null) return null;
        Set<String> kept = new LinkedHashSet<>();
        for (String person : people) if (!excluded.contains(person) && inScope(leaf, person, record)) kept.add(person);
        return kept;
    }

    /** Whether someone may fill a leaf now: in the remembered pool (or holding the role, for an open one), in scope, not excluded. */
    boolean member(Gate.Leaf leaf, String email, BaobabDocument record, Set<String> remembered, Set<String> excluded, Map<String, Set<String>> rolesCache) {
        if (excluded.contains(email)) return false;
        if (remembered != null && !remembered.contains(email)) return false;
        if (leaf.pool() == Gate.Pool.ROLE && !rolesOf(email, rolesCache).contains(leaf.value())) return false;
        if (remembered == null && leaf.pool() != Gate.Pool.ROLE) return false;
        return inScope(leaf, email, record);
    }

    /** The evaluator's view of a step: remembered pools and live membership, with exclusions applied. */
    GateEvaluator.People view(Gate gate, BaobabDocument record, List<Set<String>> remembered, Set<String> excluded) {
        return view(gate, record, remembered, excluded, Map.of());
    }

    /** As above, with people who took a place in a group (reassigned): they count toward it without its role or scope. */
    GateEvaluator.People view(Gate gate, BaobabDocument record, List<Set<String>> remembered, Set<String> excluded, Map<Integer, Set<String>> seats) {
        List<Gate.Leaf> leaves = gate.leaves();
        Map<String, Set<String>> roles = new HashMap<>();
        return new GateEvaluator.People() {
            public boolean member(Gate.Leaf leaf, String user) {
                int i = index(leaf);
                if (seats.getOrDefault(i, Set.of()).contains(user)) return !excluded.contains(user);
                return WorkflowPeople.this.member(leaf, user, record, remembered.get(i), excluded, roles);
            }

            public int size(Gate.Leaf leaf, Set<String> snapshot) {
                Set<String> seated = seats.getOrDefault(index(leaf), Set.of());
                return (int) snapshot.stream().filter(user -> !seated.contains(user)).count();
            }

            public Set<String> snapshot(Gate.Leaf leaf) {
                return remembered.get(index(leaf));
            }

            private int index(Gate.Leaf leaf) {
                for (int i = 0; i < leaves.size(); i++) if (leaves.get(i) == leaf) return i;
                return leaves.indexOf(leaf);
            }
        };
    }

    /**
     * Like {@link #view}, but a role nobody had to remember is filled with its members now, so the evaluator can tell
     * whether the people there today could still get a step through. A role above {@link #REMEMBERED} stays open
     * (it is taken to have enough people).
     */
    GateEvaluator.People staffing(Gate gate, BaobabDocument record, List<Set<String>> remembered, Set<String> excluded, Map<Integer, Set<String>> seats) {
        // People remembered when the step opened may have left since: only those still active can decide now.
        Set<String> everyone = new LinkedHashSet<>();
        remembered.stream().filter(Objects::nonNull).forEach(everyone::addAll);
        seats.values().forEach(everyone::addAll);
        Set<String> stillActive = activeOf(everyone);
        List<Set<String>> filled = new ArrayList<>();
        for (Set<String> pool : remembered) filled.add(pool == null ? null : keepActive(pool, stillActive));
        Map<Integer, Set<String>> activeSeats = new HashMap<>();
        seats.forEach((group, people) -> activeSeats.put(group, keepActive(people, stillActive)));
        List<Gate.Leaf> leaves = gate.leaves();
        for (int i = 0; i < leaves.size() && i < filled.size(); i++)
            if (filled.get(i) == null && leaves.get(i).pool() == Gate.Pool.ROLE) filled.set(i, roleMembers(leaves.get(i).value()));
        GateEvaluator.People live = view(gate, record, remembered, excluded, activeSeats);
        return new GateEvaluator.People() {
            public boolean member(Gate.Leaf leaf, String user) {
                return live.member(leaf, user);
            }

            public Set<String> snapshot(Gate.Leaf leaf) {
                int i = leaves.indexOf(leaf);
                return i >= 0 && i < filled.size() ? filled.get(i) : null;
            }

            public int size(Gate.Leaf leaf, Set<String> snapshot) {
                int i = leaves.indexOf(leaf);
                // A pool counted when the step opened keeps its size then; one filled now only lists who could decide.
                return i >= 0 && i < remembered.size() && remembered.get(i) != null ? live.size(leaf, snapshot) : snapshot.size();
            }
        };
    }

    /** Keys My approvals matches for someone: {@code user:email} and {@code role:Name} for each role they hold. */
    List<String> poolKeys(String email, Iterable<String> roles) {
        List<String> keys = new ArrayList<>();
        keys.add("user:" + normal(email));
        for (String role : roles) keys.add("role:" + role);
        return keys;
    }

    /** Pool keys a leaf files its step under: a role stays one key; a single person or app rule is filed per person. */
    List<String> keysOf(Gate.Leaf leaf, Set<String> remembered) {
        if (leaf.pool() == Gate.Pool.ROLE) return List.of(leaf.poolKey());
        return remembered == null ? List.of() : remembered.stream().map(person -> "user:" + person).toList();
    }

    /**
     * Remembers a lookup for the rest of this web request, so a page checking thousands of waiting steps asks the
     * database once per person or role rather than once per step. Outside a request (jobs) it asks every time.
     */
    @SuppressWarnings("unchecked")
    private <T> T perRequest(String key, Supplier<T> load) {
        var attributes = RequestContextHolder.getRequestAttributes();
        if (attributes == null) return load.get();
        String name = WorkflowPeople.class.getName() + "|" + tenant() + "|" + key;
        Object known = attributes.getAttribute(name, RequestAttributes.SCOPE_REQUEST);
        if (known != null) return (T) known;
        T loaded = load.get();
        if (loaded != null) attributes.setAttribute(name, loaded, RequestAttributes.SCOPE_REQUEST);
        return loaded;
    }

    Set<String> rolesOf(String email, Map<String, Set<String>> cache) {
        return cache.computeIfAbsent(normal(email), key -> perRequest("roles|" + key, () -> {
            List<String> names = jdbc.queryForList("SELECT r.role_name FROM " + db.table(BaobabConstants.Resources.ROLE) + " r WHERE r.tenant_id = ? AND r.id IN ("
                    + " SELECT u.primary_role FROM " + db.table(BaobabConstants.Resources.USER) + " u WHERE u.tenant_id = ? AND LOWER(u.email) = ?"
                    + " UNION SELECT a.role FROM " + db.table(BaobabConstants.Resources.USER_ROLE_ASSIGNMENT) + " a JOIN " + db.table(BaobabConstants.Resources.USER)
                    + " u ON u.id = a.parent_id WHERE u.tenant_id = ? AND LOWER(u.email) = ? AND a.parenttype = 'User')",
                    String.class, tenant(), tenant(), key, tenant(), key);
            return Set.copyOf(names);
        }));
    }

    private static Set<String> keepActive(Set<String> people, Set<String> active) {
        Set<String> kept = new LinkedHashSet<>(people);
        kept.retainAll(active);
        return kept;
    }

    /** Whether a user exists in this workspace and is not disabled. */
    boolean active(String email) {
        return perRequest("active|" + normal(email), () -> !activeOf(List.of(email)).isEmpty());
    }

    /** Which of these people are users of this workspace who are not disabled; at most a few hundred are asked at once. */
    Set<String> activeOf(Collection<String> emails) {
        Set<String> wanted = new LinkedHashSet<>();
        emails.forEach(email -> wanted.add(normal(email)));
        Set<String> active = new LinkedHashSet<>();
        List<String> all = List.copyOf(wanted);
        for (int from = 0; from < all.size(); from += 500) {
            List<String> part = all.subList(from, Math.min(all.size(), from + 500));
            List<Object> args = new ArrayList<>();
            args.add(tenant());
            args.addAll(part);
            active.addAll(jdbc.queryForList("SELECT LOWER(email) FROM " + db.table(BaobabConstants.Resources.USER) + " WHERE tenant_id = ?"
                    + " AND (enabled IS NULL OR enabled = TRUE) AND (status IS NULL OR status <> 'Disabled') AND LOWER(email) IN ("
                    + String.join(",", Collections.nCopies(part.size(), "?")) + ")", String.class, args.toArray()));
        }
        return active;
    }

    /** Active users holding a role, or null when there are more than {@link #REMEMBERED}. */
    private Set<String> roleMembers(String roleName) {
        Optional<Set<String>> members = perRequest("members|" + roleName, () -> Optional.ofNullable(loadRoleMembers(roleName)));
        return members.orElse(null);
    }

    private Set<String> loadRoleMembers(String roleName) {
        List<Object> ids = jdbc.queryForList("SELECT id FROM " + db.table(BaobabConstants.Resources.ROLE) + " WHERE tenant_id = ? AND role_name = ?",
                Object.class, tenant(), roleName);
        if (ids.isEmpty()) return Set.of();
        Object roleId = ids.getFirst();
        List<String> emails = new ArrayList<>();
        jdbc.query("SELECT email FROM " + db.table(BaobabConstants.Resources.USER) + " WHERE tenant_id = ?"
                        + " AND (enabled IS NULL OR enabled = TRUE) AND (status IS NULL OR status <> 'Disabled')"
                        + " AND (primary_role = ? OR id IN (SELECT parent_id FROM " + db.table(BaobabConstants.Resources.USER_ROLE_ASSIGNMENT)
                        + " WHERE role = ? AND parenttype = 'User')) ORDER BY email",
                (ResultSetExtractor<Void>) rows -> {
                    // Reads one past the limit at most, so a role of 100,000 people costs 1,001 rows, not 100,000.
                    while (emails.size() <= REMEMBERED && rows.next()) emails.add(rows.getString(1));
                    return null;
                }, tenant(), roleId, roleId);
        if (emails.size() > REMEMBERED) return null;
        Set<String> people = new LinkedHashSet<>();
        emails.forEach(email -> people.add(normal(email)));
        return people;
    }

    /** The email of the user a Link-to-User field names. */
    Optional<String> fieldUser(BaobabDocument record, String field) {
        Object value = record.fieldValue(field);
        if (value == null || value.toString().isBlank()) return Optional.empty();
        String key = value.toString().trim();
        if (key.contains("@")) return Optional.of(normal(key));
        return perRequest("user|" + key, () -> documents.getDocument(BaobabConstants.Resources.USER, key)
                .map(user -> user.fieldValue("email")).map(Object::toString).map(WorkflowPeople::normal));
    }

    private Set<String> ruleUsers(String rule, BaobabDocument record) {
        List<String> people;
        try {
            people = catalog.approverPeople(rule, record);
        } catch (RuntimeException failure) {
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP, WorkflowEngine.failed(failure, "The approver rule \"" + rule + "\" failed."), List.of(), failure);
        }
        if (people.size() > MAX_RULE_PEOPLE)
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP, "The approver rule \"" + rule + "\" named more than " + MAX_RULE_PEOPLE + " people. Use a role.");
        Set<String> result = new LinkedHashSet<>();
        people.forEach(person -> result.add(normal(person)));
        return result;
    }

    private boolean inScope(Gate.Leaf leaf, String email, BaobabDocument record) {
        if (leaf.scope() == null) return true;
        try {
            return catalog.scope(leaf.scope()).orElseThrow().covers(email, record);
        } catch (RuntimeException failure) {
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP, WorkflowEngine.failed(failure, "The scope \"" + leaf.scope() + "\" failed."), List.of(), failure);
        }
    }

    /** A person's superior: an app's {@link WorkflowSuperiors} if it declares one, otherwise their Reports To. */
    Optional<String> superiorOf(String email) {
        try {
            return superiors.superiorOf(email).map(WorkflowPeople::normal).filter(found -> !found.isBlank() && !found.equals(email));
        } catch (RuntimeException failure) {
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP, WorkflowEngine.failed(failure, "Finding the manager of " + email + " failed."), List.of(), failure);
        }
    }

    /** Whether a superior may give work to this person: an app's {@link com.baobab.core.workflow.WorkflowTeams}, else their direct reports. */
    boolean inTeam(String superior, String person) {
        try {
            return teams.inTeam(normal(superior), normal(person));
        } catch (RuntimeException failure) {
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP, WorkflowEngine.failed(failure, "Checking " + person + "'s team failed."), List.of(), failure);
        }
    }

    /** Who a superior may give work to, for listing: the app's team, else the people who report to them; at most 500. */
    List<String> team(String superior) {
        List<String> listed;
        try {
            listed = teams.members(normal(superior), TEAM_LISTED);
        } catch (RuntimeException failure) {
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP, WorkflowEngine.failed(failure, "Listing " + superior + "'s team failed."), List.of(), failure);
        }
        if (listed != null && !listed.isEmpty()) return listed.stream().limit(TEAM_LISTED).map(WorkflowPeople::normal).toList();
        String table = db.table(BaobabConstants.Resources.USER);
        return jdbc.queryForList("SELECT LOWER(u.email) FROM " + table + " u JOIN " + table + " m ON m.id = u.reports_to AND m.tenant_id = u.tenant_id"
                + " WHERE u.tenant_id = ? AND LOWER(m.email) = ? ORDER BY u.email LIMIT " + TEAM_LISTED, String.class, tenant(), normal(superior));
    }

    private static final int TEAM_LISTED = 500;

    /**
     * Active users matching the search by name or email, alphabetical, at most {@code limit}: only those in {@code only}
     * when given, never those in {@code excluded}.
     */
    List<BaobabWorkflows.Person> choices(String query, List<String> only, Set<String> excluded, int limit) {
        if (only != null && only.isEmpty()) return List.of();
        String term = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (term.length() > 100) term = term.substring(0, 100);
        String like = "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        List<Object> args = new ArrayList<>(List.of(tenant(), like, like));
        StringBuilder sql = new StringBuilder("SELECT email, first_name, last_name FROM " + db.table(BaobabConstants.Resources.USER)
                + " WHERE tenant_id = ? AND (enabled IS NULL OR enabled = TRUE) AND (status IS NULL OR status <> 'Disabled')"
                + " AND (LOWER(email) LIKE ? ESCAPE '\\' OR LOWER(COALESCE(first_name, '') || ' ' || COALESCE(last_name, '')) LIKE ? ESCAPE '\\')");
        if (only != null) {
            sql.append(" AND LOWER(email) IN (").append(String.join(",", Collections.nCopies(only.size(), "?"))).append(")");
            args.addAll(only);
        }
        sql.append(" ORDER BY first_name, last_name, email LIMIT ").append(limit + Math.min(excluded.size(), 50));
        List<BaobabWorkflows.Person> found = new ArrayList<>();
        for (Map<String, Object> row : jdbc.queryForList(sql.toString(), args.toArray())) {
            String email = normal(String.valueOf(row.get("email")));
            if (excluded.contains(email) || found.size() >= limit) continue;
            String full = (Objects.toString(row.get("first_name"), "") + " " + Objects.toString(row.get("last_name"), "")).trim();
            found.add(new BaobabWorkflows.Person(email, full.isEmpty() ? email : full));
        }
        return found;
    }

    /** Baobab's own: the user's Reports To. */
    private Optional<String> reportsTo(String email) {
        List<String> emails = jdbc.queryForList("SELECT m.email FROM " + db.table(BaobabConstants.Resources.USER) + " u JOIN " + db.table(BaobabConstants.Resources.USER)
                + " m ON m.id = u.reports_to AND m.tenant_id = u.tenant_id WHERE u.tenant_id = ? AND LOWER(u.email) = ?", String.class, tenant(), normal(email));
        return emails.isEmpty() || emails.getFirst() == null ? Optional.empty() : Optional.of(emails.getFirst());
    }

    static String normal(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static String tenant() {
        return TenantContext.requireTenantId();
    }
}
