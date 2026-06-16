package com.baobab.core.service;

import com.baobab.core.document.User;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Set;

@Service
@Slf4j
public class UserService extends DocumentService<User> {

    private static final Set<String> ALLOWED_STATUSES = Set.of("Active", "Disabled", "Invited", "Locked");

    public UserService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, User.class);
    }

    @Override
    protected void beforeValidate(User doc) {
        doc.setEmail(normalizeEmail(doc.getEmail()));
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
            return Boolean.FALSE.equals(enabled) ? "Disabled" : "Active";
        }
        if (Boolean.FALSE.equals(enabled) && "Active".equalsIgnoreCase(status.trim())) {
            return "Disabled";
        }
        return switch (status.trim().toLowerCase(Locale.ROOT)) {
            case "active" -> "Active";
            case "disabled" -> "Disabled";
            case "invited" -> "Invited";
            case "locked" -> "Locked";
            default -> status.trim();
        };
    }
}
