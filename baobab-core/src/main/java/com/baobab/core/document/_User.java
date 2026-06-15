package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;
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
}
