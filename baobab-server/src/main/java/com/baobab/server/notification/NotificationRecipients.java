package com.baobab.server.notification;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.notification.BaobabRecipientResolver;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.ResolvedRecipient;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Turns recipients into people: users with their email and phone, or bare addresses. Disabled users are skipped. */
@Component
public class NotificationRecipients {
    private final GenericDocumentService documents;
    private final JdbcTemplate jdbc;
    private final BaobabDB db;
    private final Map<String, BaobabRecipientResolver> resolvers = new LinkedHashMap<>();
    private final BaobabNotificationProperties properties;

    public NotificationRecipients(GenericDocumentService documents, JdbcTemplate jdbc, BaobabDB db, List<BaobabRecipientResolver> resolvers,
                                  BaobabNotificationProperties properties) {
        this.documents = documents;
        this.jdbc = jdbc;
        this.db = db;
        this.properties = properties;
        resolvers.forEach(resolver -> this.resolvers.put(resolver.kind().trim().toLowerCase(), resolver));
    }

    public List<ResolvedRecipient> resolve(List<Recipient> recipients, BaobabDocument document) {
        Map<String, ResolvedRecipient> people = new LinkedHashMap<>();
        for (Recipient recipient : recipients) {
            for (ResolvedRecipient person : resolve(recipient, document)) {
                people.putIfAbsent(person.key(), person);
                if (people.size() > properties.getMaxRecipients())
                    throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                            "A notification reaches at most " + properties.getMaxRecipients() + " people.");
            }
        }
        return List.copyOf(people.values());
    }

    private List<ResolvedRecipient> resolve(Recipient recipient, BaobabDocument document) {
        return switch (recipient.kind()) {
            case Recipient.USER -> user(recipient.value()).map(List::of).orElseGet(List::of);
            case Recipient.EMAIL -> List.of(ResolvedRecipient.ofEmail(recipient.value()));
            case Recipient.PHONE -> List.of(ResolvedRecipient.ofPhone(recipient.value()));
            case Recipient.ROLE -> role(recipient.value());
            case Recipient.OWNER -> document == null ? List.of() : user(document.getOwner()).map(List::of).orElseGet(List::of);
            case Recipient.FIELD -> field(recipient.value(), document);
            default -> {
                BaobabRecipientResolver resolver = resolvers.get(recipient.kind());
                if (resolver == null)
                    throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                            "Unknown recipient kind \"" + recipient.kind() + "\".");
                yield resolver.resolve(recipient.value(), document);
            }
        };
    }

    /** An enabled workspace user by email, as a recipient. */
    public Optional<ResolvedRecipient> user(String email) {
        if (email == null || email.isBlank()) return Optional.empty();
        return documents.getDocument(BaobabConstants.Resources.USER, email.trim().toLowerCase())
                .filter(NotificationRecipients::active)
                .map(NotificationRecipients::person);
    }

    /** A User link field stores the user's id, not their email. */
    private Optional<ResolvedRecipient> userById(String value) {
        java.util.UUID id;
        try {
            id = java.util.UUID.fromString(value);
        } catch (IllegalArgumentException notAnId) {
            return Optional.empty();
        }
        List<String> emails = jdbc.queryForList("SELECT email FROM " + db.table(BaobabConstants.Resources.USER) + " WHERE tenant_id = ? AND id = ?",
                String.class, TenantContext.requireTenantId(), id);
        return emails.isEmpty() ? Optional.empty() : user(emails.get(0));
    }

    private List<ResolvedRecipient> role(String roleName) {
        List<Object> ids = List.of(roleId(roleName));
        List<ResolvedRecipient> people = new ArrayList<>();
        String after = null;
        while (true) {
            Members page = roleMembers(ids, after, ROLE_PAGE);
            people.addAll(page.people());
            if (people.size() > properties.getMaxRecipients() || !page.more()) return people;
            after = page.last();
        }
    }

    /** A page of a role's people; {@code last} is where the next page starts. */
    public record Members(List<ResolvedRecipient> people, String last, boolean more) {
    }

    /** People of roles are read this many at a time: one query for their emails, one for their details. */
    static final int ROLE_PAGE = 200;

    /** A role's id by name; refused when there is no such role. */
    public Object roleId(String roleName) {
        return documents.getList(BaobabConstants.Resources.ROLE, List.of(new FilterCriterion("role_name", SqlFilterOperator.EQ, roleName)), 1, 0)
                .stream().findFirst().map(BaobabDocument::getId)
                .orElseThrow(() -> new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "No role named \"" + roleName + "\"."));
    }

    /** The active people holding any of these roles (primary or added), each once. */
    private String membersWhere(int roles) {
        String marks = String.join(", ", java.util.Collections.nCopies(roles, "?"));
        return " FROM " + db.table(BaobabConstants.Resources.USER) + " WHERE tenant_id = ? AND enabled = ? AND (status IS NULL OR status <> 'Disabled')"
                + " AND (primary_role IN (" + marks + ") OR id IN (SELECT parent_id FROM " + db.table(BaobabConstants.Resources.USER_ROLE_ASSIGNMENT)
                + " WHERE role IN (" + marks + ") AND parenttype = 'User'))";
    }

    /** How many active people hold any of these roles, counted in the database. */
    public long countRoleMembers(List<Object> roleIds) {
        if (roleIds.isEmpty()) return 0;
        List<Object> args = new ArrayList<>(List.of(TenantContext.requireTenantId(), true));
        args.addAll(roleIds);
        args.addAll(roleIds);
        Long count = jdbc.queryForObject("SELECT COUNT(*)" + membersWhere(roleIds.size()), Long.class, args.toArray());
        return count == null ? 0 : count;
    }

    /** How many of these emails belong to people holding any of these roles: to count a mixed audience once. */
    public long countRoleMembersAmong(List<Object> roleIds, java.util.Collection<String> emails) {
        if (roleIds.isEmpty() || emails.isEmpty()) return 0;
        long found = 0;
        List<String> all = List.copyOf(emails);
        for (int from = 0; from < all.size(); from += ROLE_PAGE) {
            List<String> chunk = all.subList(from, Math.min(all.size(), from + ROLE_PAGE));
            List<Object> args = new ArrayList<>(List.of(TenantContext.requireTenantId(), true));
            args.addAll(roleIds);
            args.addAll(roleIds);
            args.addAll(chunk);
            Long count = jdbc.queryForObject("SELECT COUNT(*)" + membersWhere(roleIds.size()) + " AND email IN ("
                    + String.join(", ", java.util.Collections.nCopies(chunk.size(), "?")) + ")", Long.class, args.toArray());
            found += count == null ? 0 : count;
        }
        return found;
    }

    /** The next {@code size} people of these roles after {@code afterEmail} (null for the first), in email order. */
    public Members roleMembers(List<Object> roleIds, String afterEmail, int size) {
        if (roleIds.isEmpty()) return new Members(List.of(), null, false);
        List<Object> args = new ArrayList<>(List.of(TenantContext.requireTenantId(), true));
        args.addAll(roleIds);
        args.addAll(roleIds);
        String sql = "SELECT email" + membersWhere(roleIds.size());
        if (afterEmail != null) {
            sql += " AND email > ?";
            args.add(afterEmail);
        }
        List<String> emails = jdbc.queryForList(sql + " ORDER BY email FETCH FIRST " + Math.max(1, size) + " ROWS ONLY", String.class, args.toArray());
        if (emails.isEmpty()) return new Members(List.of(), null, false);
        Map<String, ResolvedRecipient> byEmail = new LinkedHashMap<>();
        for (BaobabDocument user : documents.getList(BaobabConstants.Resources.USER,
                List.of(new FilterCriterion("email", SqlFilterOperator.IN, emails)), emails.size(), 0)) {
            if (active(user)) byEmail.put(String.valueOf(user.fieldValue("email")), person(user));
        }
        List<ResolvedRecipient> people = new ArrayList<>();
        for (String email : emails) {
            ResolvedRecipient person = byEmail.get(email);
            if (person != null) people.add(person);
        }
        // The next page starts after the last email read, whether or not that person could be reached.
        return new Members(people, emails.get(emails.size() - 1), emails.size() >= Math.max(1, size));
    }

    /** Recipients other than roles, as people; roles are read in pages by {@link #roleMembers}. */
    public List<ResolvedRecipient> resolveExceptRoles(List<Recipient> recipients, BaobabDocument document) {
        return resolve(recipients.stream().filter(recipient -> !Recipient.ROLE.equals(recipient.kind())).toList(), document);
    }

    /** At most how many people these recipients reach: the others resolved, plus the roles' people counted. */
    public long audience(List<Recipient> recipients, BaobabDocument document) {
        List<Object> roles = recipients.stream().filter(recipient -> Recipient.ROLE.equals(recipient.kind()))
                .map(recipient -> roleId(recipient.value())).distinct().toList();
        return resolveExceptRoles(recipients, document).size() + countRoleMembers(roles);
    }

    private List<ResolvedRecipient> field(String fieldname, BaobabDocument document) {
        if (document == null)
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                    "A field recipient needs the notification's document.");
        Object value = document.fieldValue(fieldname);
        if (value == null || value.toString().isBlank()) return List.of();
        String text = value.toString().trim();
        Optional<ResolvedRecipient> user = userById(text).or(() -> user(text));
        if (user.isPresent()) return List.of(user.get());
        if (text.contains("@")) return List.of(ResolvedRecipient.ofEmail(text));
        if (text.matches("\\+?[0-9 ()-]{6,20}")) return List.of(ResolvedRecipient.ofPhone(text));
        return List.of();
    }

    private static boolean active(BaobabDocument user) {
        Object enabled = user.fieldValue("enabled");
        Object status = user.fieldValue("status");
        return !Boolean.FALSE.equals(enabled) && !"Disabled".equals(status);
    }

    private static ResolvedRecipient person(BaobabDocument user) {
        Object email = user.fieldValue("email");
        Object phone = user.fieldValue("phone");
        Object name = user.fieldValue("display_name");
        return new ResolvedRecipient(email == null ? user.getName() : email.toString(), email == null ? null : email.toString(),
                phone == null || phone.toString().isBlank() ? null : phone.toString(), name == null ? null : name.toString());
    }
}
