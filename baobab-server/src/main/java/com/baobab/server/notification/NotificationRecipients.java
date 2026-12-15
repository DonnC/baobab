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
        Optional<BaobabDocument> role = documents.getList(BaobabConstants.Resources.ROLE,
                List.of(new FilterCriterion("role_name", SqlFilterOperator.EQ, roleName)), 1, 0).stream().findFirst();
        if (role.isEmpty())
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "No role named \"" + roleName + "\".");
        Object roleId = role.get().getId();
        List<String> emails = jdbc.queryForList("SELECT email FROM " + db.table(BaobabConstants.Resources.USER) + " WHERE tenant_id = ? AND (primary_role = ? OR id IN"
                        + " (SELECT parent_id FROM " + db.table(BaobabConstants.Resources.USER_ROLE_ASSIGNMENT) + " WHERE role = ? AND parenttype = 'User'))",
                String.class, TenantContext.requireTenantId(), roleId, roleId);
        List<ResolvedRecipient> people = new ArrayList<>();
        for (String email : emails) {
            user(email).ifPresent(people::add);
            if (people.size() > properties.getMaxRecipients()) break;
        }
        return people;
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
