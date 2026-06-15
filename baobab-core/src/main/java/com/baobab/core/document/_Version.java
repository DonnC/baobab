package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _Version extends BaobabDocument {

    private String refDoctype;
    private String refId;
    private String changedBy;

    public String getChanges() {
        return readDataValue("changes", String.class);
    }

    public void setChanges(String changes) {
        putDataValue("changes", changes);
    }
}
