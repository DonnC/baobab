package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _Role extends BaobabDocument {

    private String roleName;

    public String getDescription() {
        return readDataValue("description", String.class);
    }

    public void setDescription(String description) {
        putDataValue("description", description);
    }
}
