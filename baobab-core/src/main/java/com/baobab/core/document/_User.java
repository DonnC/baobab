package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _User extends BaobabDocument {

    private String email;
    private String firstName;
    private String lastName;
    private Boolean enabled;
    private String status;
    private UUID primaryRole;
    private Role primaryRoleDoc;
    private UUID reportsTo;
    private Boolean clientAuthEnabled;
    private String clientId;

    public String getDisplayName() {
        return readDataValue("display_name", String.class);
    }

    public void setDisplayName(String displayName) {
        putDataValue("display_name", displayName);
    }

    public String getPhone() {
        return readDataValue("phone", String.class);
    }

    public void setPhone(String phone) {
        putDataValue("phone", phone);
    }

    public LocalDateTime getLastLoginAt() {
        return readLocalDateTimeDataValue("last_login_at");
    }

    public void setLastLoginAt(LocalDateTime lastLoginAt) {
        putDataValue("last_login_at", lastLoginAt);
    }

    @SuppressWarnings("unchecked")
    public List<GenericDocument> getRoleAssignments() {
        Object value = readDataValue("role_assignments", Object.class);
        return value instanceof List<?> rows ? (List<GenericDocument>) rows : List.of();
    }

    public void setRoleAssignments(List<GenericDocument> roleAssignments) {
        putDataValue("role_assignments", roleAssignments);
    }

    public String getClientLabel() {
        return readDataValue("client_label", String.class);
    }

    public void setClientLabel(String clientLabel) {
        putDataValue("client_label", clientLabel);
    }

    public String getClientSecret() {
        return readDataValue("client_secret", String.class);
    }

    public void setClientSecret(String clientSecret) {
        putDataValue("client_secret", clientSecret);
    }

    public String getClientSecretHash() {
        return readDataValue("client_secret_hash", String.class);
    }

    public void setClientSecretHash(String clientSecretHash) {
        putDataValue("client_secret_hash", clientSecretHash);
    }

    public LocalDateTime getClientSecretRotatedAt() {
        return readLocalDateTimeDataValue("client_secret_rotated_at");
    }

    public void setClientSecretRotatedAt(LocalDateTime clientSecretRotatedAt) {
        putDataValue("client_secret_rotated_at", clientSecretRotatedAt);
    }

    public LocalDateTime getClientLastUsedAt() {
        return readLocalDateTimeDataValue("client_last_used_at");
    }

    public void setClientLastUsedAt(LocalDateTime clientLastUsedAt) {
        putDataValue("client_last_used_at", clientLastUsedAt);
    }
}
