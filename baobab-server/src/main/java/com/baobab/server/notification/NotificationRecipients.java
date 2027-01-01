package com.baobab.server.notification;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.notification.BaobabRecipientResolver;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.ResolvedRecipient;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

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

    /**
     * Everyone these recipients reach, each once, in memory. For a small audience: a notification above
     * {@code inline-recipients} reads its people a page at a time through {@link #audienceOf} and {@link #members}.
     */
    public List<ResolvedRecipient> resolve(List<Recipient> recipients, BaobabDocument document) {
        Map<String, ResolvedRecipient> people = new LinkedHashMap<>();
        for (Recipient recipient : recipients) {
            for (ResolvedRecipient person : resolve(recipient, document)) {
                people.putIfAbsent(person.key(), person);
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
            case Recipient.EVERYONE -> everyone(new Audience(List.of(EVERYONE), List.of(), List.of()));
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
        UUID id;
        try {
            id = UUID.fromString(value);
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
            Members page = members(ids, List.of(), after, BaobabPages.defaultSize());
            people.addAll(page.people());
            if (!page.more()) return people;
            after = page.last();
        }
    }

    /**
     * Who a notification reaches, without loading them: its roles and named workspace users as one database
     * condition (so a person in both is one row), and addresses outside the workspace, which are few.
     *
     * @param roles   role ids
     * @param users   the emails of named, owner, field and app-resolved users
     * @param outside email addresses and phone numbers that are not workspace users
     */
    public record Audience(List<Object> roles, List<String> users, List<ResolvedRecipient> outside) {
    }

    /** The audience of these recipients: roles stay conditions; everyone else is resolved now (they are named). */
    public Audience audienceOf(List<Recipient> recipients, BaobabDocument document) {
        List<Object> roles = new ArrayList<>();
        Set<String> users = new LinkedHashSet<>();
        Map<String, ResolvedRecipient> outside = new LinkedHashMap<>();
        for (Recipient recipient : recipients) {
            if (Recipient.EVERYONE.equals(recipient.kind())) {
                if (!roles.contains(EVERYONE)) roles.add(EVERYONE);
                continue;
            }
            if (Recipient.ROLE.equals(recipient.kind())) {
                Object id = roleId(recipient.value());
                if (!roles.contains(id)) roles.add(id);
                continue;
            }
            // A named user stays a name: the database reads only enabled users of the workspace, so a mistyped or
            // disabled one is counted as not reached instead of disappearing here.
            if (Recipient.USER.equals(recipient.kind())) {
                if (recipient.value() != null && !recipient.value().isBlank()) users.add(recipient.value().trim().toLowerCase());
                continue;
            }
            for (ResolvedRecipient person : resolve(recipient, document)) {
                if (person.user() != null && !person.user().isBlank()) users.add(person.user().toLowerCase());
                else outside.putIfAbsent(person.key(), person);
            }
        }
        return new Audience(List.copyOf(roles), List.copyOf(users), List.copyOf(outside.values()));
    }

    /** How many people the audience reaches, each once: workspace users counted in the database. */
    public long count(Audience audience) {
        return countMembers(audience.roles(), audience.users()) + audience.outside().size();
    }

    /** Everyone in the audience, in memory, read a page at a time: for a small audience only. */
    public List<ResolvedRecipient> everyone(Audience audience) {
        List<ResolvedRecipient> people = new ArrayList<>(audience.outside());
        String after = null;
        while (true) {
            Members page = members(audience.roles(), audience.users(), after, BaobabPages.defaultSize());
            people.addAll(page.people());
            if (!page.more()) return people;
            after = page.last();
        }
    }

    /** A page of people; {@code last} is where the next page starts. */
    public record Members(List<ResolvedRecipient> people, String last, boolean more) {
    }

    /** A role's id by name; refused when there is no such role. */
    public Object roleId(String roleName) {
        return documents.getList(BaobabConstants.Resources.ROLE, List.of(new FilterCriterion("role_name", SqlFilterOperator.EQ, roleName)), 1, 0)
                .stream().findFirst().map(BaobabDocument::getId)
                .orElseThrow(() -> new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "No role named \"" + roleName + "\"."));
    }

    /**
     * Named workspace users of an audience: a list sent to the database as one array value (no limit on how many), or
     * the ones staged for a large notification's background writing, so they need not travel in the job's arguments.
     */
    public record Named(List<String> listed, String staged) {
        public Named {
            listed = listed == null ? List.of() : listed;
        }

        public static Named of(List<String> emails) {
            return new Named(emails, null);
        }

        public static Named stagedFor(String notification) {
            return new Named(List.of(), notification);
        }

        boolean none() {
            return staged == null && listed.isEmpty();
        }
    }

    /**
     * Stands for every enabled user among an audience's roles, so "everyone" is paged, counted and written in the
     * background exactly like a role, without listing anyone.
     */
    public static final String EVERYONE = "*";

    private static List<Object> realRoles(List<Object> roles) {
        return roles.stream().filter(role -> !EVERYONE.equals(String.valueOf(role))).toList();
    }

    /** The active people holding any of these roles (primary or added) or named by email, each once. */
    private String membersWhere(List<Object> audienceRoles, Named users) {
        List<String> any = new ArrayList<>();
        if (audienceRoles.size() > realRoles(audienceRoles).size()) any.add("1 = 1");
        int roles = realRoles(audienceRoles).size();
        if (roles > 0) {
            String marks = String.join(", ", Collections.nCopies(roles, "?"));
            any.add("primary_role IN (" + marks + ") OR id IN (SELECT parent_id FROM " + db.table(BaobabConstants.Resources.USER_ROLE_ASSIGNMENT)
                    + " WHERE role IN (" + marks + ") AND parenttype = 'User')");
        }
        if (users.staged() != null) any.add("lower(email) IN (SELECT email FROM " + STAGED + " WHERE tenant_id = ? AND notification = ?)");
        else if (!users.listed().isEmpty()) any.add("lower(email) = ANY(?)");
        return " FROM " + db.table(BaobabConstants.Resources.USER) + " WHERE tenant_id = ? AND enabled = ? AND (status IS NULL OR status <> 'Disabled')"
                + " AND (" + (any.isEmpty() ? "1 = 0" : String.join(" OR ", any)) + ")";
    }

    private static List<Object> membersArgs(List<Object> roles, Named users) {
        String tenant = TenantContext.requireTenantId();
        List<Object> args = new ArrayList<>(List.of(tenant, true));
        args.addAll(realRoles(roles));
        args.addAll(realRoles(roles));
        if (users.staged() != null) args.addAll(List.of(tenant, users.staged()));
        else if (!users.listed().isEmpty()) args.add(users.listed().toArray(String[]::new));
        return args;
    }

    /** How many active people hold any of these roles or are named by email, each once, counted in the database. */
    public long countMembers(List<Object> roles, List<String> users) {
        return countMembers(roles, Named.of(users));
    }

    public long countMembers(List<Object> roles, Named users) {
        if (roles.isEmpty() && users.none()) return 0;
        Long count = jdbc.queryForObject("SELECT COUNT(*)" + membersWhere(roles, users), Long.class,
                membersArgs(roles, users).toArray());
        return count == null ? 0 : count;
    }

    /** Where a large notification's named workspace users wait while its deliveries are written. */
    static final String STAGED = "baobab_notification_audience";
    private volatile boolean stagingReady;

    /**
     * Made at start ({@link NotificationTables}); here only if that failed. Made in its own change, so a send's change
     * that rolls back never takes the table with it, and a race with another server that made it first is fine.
     */
    private void ensureStaging() {
        if (stagingReady) return;
        ensureStagingTable();
    }

    synchronized void ensureStagingTable() {
        if (stagingReady) return;
        Runnable create = () -> jdbc.execute("CREATE TABLE IF NOT EXISTS " + STAGED + " (tenant_id VARCHAR(64) NOT NULL, notification VARCHAR(64) NOT NULL,"
                + " email VARCHAR(320) NOT NULL, PRIMARY KEY (tenant_id, notification, email))");
        try {
            if (ownChange == null) create.run();
            else ownChange.executeWithoutResult(status -> create.run());
        } catch (RuntimeException raced) {
            // Another server, or another send, made it at the same moment: fine if it is there now.
            if (ownChange == null) jdbc.queryForList("SELECT 1 FROM " + STAGED + " WHERE 1 = 0");
            else ownChange.executeWithoutResult(status -> jdbc.queryForList("SELECT 1 FROM " + STAGED + " WHERE 1 = 0"));
        }
        stagingReady = true;
    }

    private TransactionTemplate ownChange;

    @Autowired(required = false)
    void setOwnChange(PlatformTransactionManager transactionManager) {
        ownChange = new TransactionTemplate(transactionManager);
        ownChange.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Keeps these emails for a large notification, in the sending change, a page of inserts at a time. */
    public Named stage(String notification, List<String> emails) {
        if (emails.isEmpty()) return Named.of(List.of());
        ensureStaging();
        String tenant = TenantContext.requireTenantId();
        int page = BaobabPages.defaultSize();
        for (int from = 0; from < emails.size(); from += page) {
            List<String> slice = emails.subList(from, Math.min(emails.size(), from + page));
            jdbc.batchUpdate("INSERT INTO " + STAGED + " (tenant_id, notification, email) VALUES (?, ?, ?)",
                    slice.stream().map(email -> new Object[]{tenant, notification, email}).toList());
        }
        return Named.stagedFor(notification);
    }

    /** Removes what was staged for a notification once its deliveries are written. */
    public void unstage(String notification) {
        if (!stagingReady) {
            try {
                ensureStaging();
            } catch (RuntimeException notThere) {
                return;
            }
        }
        jdbc.update("DELETE FROM " + STAGED + " WHERE tenant_id = ? AND notification = ?", TenantContext.requireTenantId(), notification);
    }

    /**
     * The next {@code size} people of these roles or emails after {@code afterEmail} (null for the first), in email
     * order: one query for their emails, one for their details. Memory holds one page.
     */
    public Members members(List<Object> roles, List<String> users, String afterEmail, int size) {
        return members(roles, Named.of(users), afterEmail, size);
    }

    public Members members(List<Object> roles, Named users, String afterEmail, int size) {
        if (roles.isEmpty() && users.none()) return new Members(List.of(), null, false);
        int page = BaobabPages.size(size);
        List<Object> args = membersArgs(roles, users);
        String sql = "SELECT email" + membersWhere(roles, users);
        if (afterEmail != null) {
            sql += " AND email > ?";
            args.add(afterEmail);
        }
        List<String> emails = jdbc.queryForList(sql + " ORDER BY email FETCH FIRST " + page + " ROWS ONLY", String.class, args.toArray());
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
        return new Members(people, emails.get(emails.size() - 1), emails.size() >= page);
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
