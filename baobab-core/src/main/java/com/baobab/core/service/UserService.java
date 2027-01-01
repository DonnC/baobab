package com.baobab.core.service;

import static com.baobab.core.security.BaobabUserFields.*;

import com.baobab.core.controller.BaobabActions;
import com.baobab.core.document.User;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabUserFields;
import com.baobab.core.security.TenantContext;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static com.baobab.core.utils.BaobabTextUtils.trimToNull;

@BaobabActions({BaobabUserFields.SYNC_USERS, BaobabUserFields.MANAGE_AUTHENTICATION})
@Service
@Slf4j
public class UserService extends DocumentService<User> {

    private static final Set<String> ALLOWED_STATUSES = Set.of(STATUS_ACTIVE, STATUS_DISABLED, STATUS_INVITED, STATUS_LOCKED);
    private final PasswordEncoder passwordEncoder;
    private final ObjectProvider<BaobabSecurityService> security;

    public UserService(BaobabDB baobabDB, BResourceRegistry resourceRegistry, PasswordEncoder passwordEncoder) {
        this(baobabDB, resourceRegistry, passwordEncoder, null);
    }

    @Autowired
    public UserService(BaobabDB baobabDB, BResourceRegistry resourceRegistry, PasswordEncoder passwordEncoder,
                       ObjectProvider<BaobabSecurityService> security) {
        super(baobabDB, resourceRegistry, User.class);
        this.passwordEncoder = passwordEncoder;
        this.security = security;
    }

    /**
     * Refuses when the signed-in person may not act on this user: below System Manager you can only manage people
     * whose roles you also hold. Used for passwords, API keys and any change to the User record.
     */
    public void requireCanManage(String email) {
        var mine = actorRoles();
        if (mine == null || email == null) return;
        var theirs = rolesOf(email);
        var missing = new TreeSet<>(theirs); missing.removeAll(mine);
        if (!missing.isEmpty())
            throw new BaobabPermissionDeniedException("You cannot manage " + email
                    + ": they hold roles you do not (" + String.join(", ", missing) + ").");
    }

    /** The signed-in person's roles, or null when they may manage anyone (system work, System Manager or Developer). */
    private Set<String> actorRoles() {
        if (security == null) return null;
        var execution = TenantContext.current();
        if (execution.isEmpty() || execution.get().systemMode()) return null;
        var service = security.getIfAvailable();
        if (service == null) return null;
        var snapshot = service.currentSnapshot();
        if (snapshot.systemMode() || snapshot.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)
                || snapshot.roles().contains(BaobabSecurityService.ROLE_DEVELOPER)) return null;
        return Set.copyOf(snapshot.roles());
    }

    private Set<String> rolesOf(String email) {
        var service = security.getObject();
        return Set.copyOf(service.resolveSnapshot(TenantContext.requireTenantId(), email, false).roles());
    }

    private Set<String> roleNames(User doc) {
        var ids = new LinkedHashSet<UUID>();
        if (doc.getPrimaryRole() != null) ids.add(doc.getPrimaryRole());
        if (doc.getRoleAssignments() != null) for (GenericDocument row : doc.getRoleAssignments()) {
            Object role = row == null ? null : row.getData().get("role");
            if (role != null && !role.toString().isBlank()) ids.add(UUID.fromString(role.toString().trim()));
        }
        var names = new TreeSet<String>();
        for (UUID id : ids) baobabDB.getDocumentById(resourceRegistry.getRequired("Role"), id).ifPresent(role -> names.add(role.getName()));
        return names;
    }

    /** Nobody gives a role they do not hold, or changes someone who holds more than they do. */
    private void requireWithinOwnRights(User doc) {
        var mine = actorRoles();
        if (mine == null) return;
        if (doc.getId() != null) {
            String previous = baobabDB.getDocumentById(resourceRegistry.getRequired("User"), doc.getId())
                    .map(row -> row.getName()).orElse(null);
            if (previous != null) requireCanManage(previous);
        }
        var given = new TreeSet<>(roleNames(doc)); given.removeAll(mine);
        if (!given.isEmpty())
            throw new BaobabPermissionDeniedException(
                    "You cannot give roles you do not hold yourself (" + String.join(", ", given) + ").");
    }

    @Override
    protected void beforeValidate(User doc) {
        doc.setEmail(normalizeEmail(doc.getEmail()));
        doc.setName(doc.getEmail());
        boolean emailTaken = baobabDB.getList(User.class, List.of(
                new FilterCriterion("email", SqlFilterOperator.EQ, doc.getEmail())), 2, 0).stream()
                .anyMatch(other -> !Objects.equals(other.getId(), doc.getId()));
        if (emailTaken) throw new BaobabValidationException("A user with this email already exists.");
        doc.setFirstName(normalizeText(doc.getFirstName()));
        doc.setLastName(normalizeText(doc.getLastName()));
        doc.setDisplayName(buildDisplayName(doc));
        if (doc.getEnabled() == null) {
            doc.setEnabled(Boolean.TRUE);
        }
        String status = normalizeStatus(doc.getStatus(), doc.getEnabled());
        doc.setStatus(status);
        if (!ALLOWED_STATUSES.contains(status)) {
            throw new BaobabValidationException("Invalid user status: " + status);
        }
        doc.setRoleAssignments(normalizeRoleAssignments(doc));
        applyMachineClientCredentials(doc);
    }

    @Override
    protected void beforeSave(User doc) {
        requireWithinOwnRights(doc);
        if (!isSystemAdministrator(doc)) {
            return;
        }
        UUID administratorRole = baobabDB.getDocument(resourceRegistry.getRequired("Role"),
                BaobabSecurityService.ROLE_SYSTEM_MANAGER).map(row -> row.getId()).orElse(null);
        if (!BaobabSecurityService.ADMIN_EMAIL.equals(doc.getName())
                || !BaobabSecurityService.ADMIN_EMAIL.equals(doc.getEmail())
                || !Boolean.TRUE.equals(doc.getEnabled()) || !STATUS_ACTIVE.equals(doc.getStatus())
                || administratorRole == null || !administratorRole.equals(doc.getPrimaryRole())) {
            throw new BaobabValidationException("The system administrator must retain its identity, active status and System Manager role.");
        }
    }

    @Override
    protected void beforeDelete(User doc) {
        requireCanManage(doc.getName());
        if (isSystemAdministrator(doc)) {
            throw new BaobabValidationException("The system administrator cannot be deleted.");
        }
    }

    private boolean isSystemAdministrator(User doc) {
        if (BaobabSecurityService.ADMIN_EMAIL.equals(doc.getName())
                || BaobabSecurityService.ADMIN_EMAIL.equalsIgnoreCase(doc.getEmail())) {
            return true;
        }
        // Look up the persisted identity, so changing the incoming name/email cannot evade the policy.
        return doc.getId() != null && baobabDB.getDocumentById(resourceRegistry.getRequired("User"), doc.getId())
                .map(row -> BaobabSecurityService.ADMIN_EMAIL.equals(row.getName())).orElse(false);
    }

    private String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new BaobabValidationException("User email is required.");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String normalizeText(String value) {
        return value == null ? null : value.trim();
    }

    private String buildDisplayName(User doc) {
        if (doc.getDisplayName() != null && !doc.getDisplayName().isBlank()) {
            return doc.getDisplayName().trim();
        }
        String firstName = normalizeText(doc.getFirstName());
        String lastName = normalizeText(doc.getLastName());
        String fullName = ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).trim();
        if (!fullName.isBlank()) {
            return fullName;
        }
        return doc.getEmail();
    }

    private String normalizeStatus(String status, Boolean enabled) {
        if (status == null || status.isBlank()) {
            return Boolean.FALSE.equals(enabled) ? STATUS_DISABLED : STATUS_ACTIVE;
        }
        if (Boolean.FALSE.equals(enabled) && STATUS_ACTIVE.equalsIgnoreCase(status.trim())) {
            return STATUS_DISABLED;
        }
        return switch (status.trim().toLowerCase(Locale.ROOT)) {
            case "active" -> STATUS_ACTIVE;
            case "disabled" -> STATUS_DISABLED;
            case "invited" -> STATUS_INVITED;
            case "locked" -> STATUS_LOCKED;
            default -> status.trim();
        };
    }

    private ArrayList<GenericDocument> normalizeRoleAssignments(User doc) {
        List<GenericDocument> roleAssignments = doc.getRoleAssignments();
        if (roleAssignments == null || roleAssignments.isEmpty()) {
            return new ArrayList<>();
        }

        ArrayList<GenericDocument> normalized = new ArrayList<>();
        LinkedHashSet<UUID> seenRoles = new LinkedHashSet<>();
        UUID primaryRole = doc.getPrimaryRole();
        for (GenericDocument row : roleAssignments) {
            if (row == null) {
                continue;
            }
            Object roleValue = row.getData().get("role");
            if (roleValue == null || roleValue.toString().isBlank()) {
                continue;
            }
            UUID roleId;
            try {
                roleId = UUID.fromString(roleValue.toString().trim());
            } catch (IllegalArgumentException ex) {
                throw new BaobabValidationException("Additional Roles contains an invalid Role reference: " + roleValue);
            }
            if (!seenRoles.add(roleId) || (primaryRole != null && primaryRole.equals(roleId))) {
                continue;
            }
            GenericDocument normalizedRow = new GenericDocument();
            normalizedRow.setResourceType("UserRoleAssignment");
            normalizedRow.getData().put("role", roleId.toString());
            normalized.add(normalizedRow);
        }
        return normalized;
    }

    private void applyMachineClientCredentials(User doc) {
        doc.setClientId(trimToNull(doc.getClientId()));
        doc.setClientLabel(trimToNull(doc.getClientLabel()));

        boolean machineClientEnabled = Boolean.TRUE.equals(doc.getClientAuthEnabled());
        String rawSecret = trimToNull(doc.getClientSecret());
        String secretHash = trimToNull(doc.getClientSecretHash());

        if (!machineClientEnabled) {
            doc.setClientId(null);
            doc.setClientLabel(null);
            doc.setClientSecretHash(null);
            doc.setClientSecretRotatedAt(null);
            doc.setClientLastUsedAt(null);
            doc.setClientSecret(null);
            return;
        }

        if (doc.getClientId() == null) {
            throw new BaobabValidationException("Client ID is required when API access is enabled.");
        }
        boolean clientIdTaken = baobabDB.getList(User.class,
                        List.of(new FilterCriterion("client_id", SqlFilterOperator.EQ, doc.getClientId())), 2, 0).stream()
                .anyMatch(other -> !Objects.equals(other.getId(), doc.getId()));
        if (clientIdTaken) {
            throw new BaobabValidationException("Client ID " + doc.getClientId() + " is already used by another user.");
        }

        if (rawSecret != null) {
            doc.setClientSecretHash(passwordEncoder.encode(rawSecret));
            doc.setClientSecretRotatedAt(LocalDateTime.now());
        }

        doc.setClientSecret(null);
    }
}
